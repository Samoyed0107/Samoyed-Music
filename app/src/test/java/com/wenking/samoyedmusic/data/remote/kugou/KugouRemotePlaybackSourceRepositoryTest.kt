package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.playback.isAutomaticCloudFallbackEligibleR1
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KClass

class KugouRemotePlaybackSourceRepositoryTest {
    @Test
    fun anonymousFinalSourceLocalPreDispatchFailureKeepsNetworkStartedFalse() {
        val attempt = PlaybackDiagnosticAttempt(7001L)
        val callFactory = Call.Factory { error("synthetic newCall pre-dispatch failure") }
        val repository = repositoryWithProductionAnonymousTransport(callFactory)

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                withContext(attempt) { repository.resolve(request()) }
            }
        }

        assertTrue(attempt.finalAttempted)
        assertFalse(attempt.finalNetworkStarted)
    }

    @Test
    fun anonymousFinalSourceMarksNetworkStartedOnlyWhenRealCallEnqueueIsReached() = runBlocking {
        val attempt = PlaybackDiagnosticAttempt(7002L)
        val callFactory = ImmediateSuccessCallFactory(SOURCE_SUCCESS_BODY)
        val repository = repositoryWithProductionAnonymousTransport(callFactory)

        val result = withContext(attempt) { repository.resolve(request()) }

        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertTrue(attempt.finalAttempted)
        assertTrue(attempt.finalNetworkStarted)
        assertEquals(1, callFactory.newCallCount.get())
        assertEquals(1, callFactory.enqueueCount.get())
    }

    @Test
    fun requestedHq_butReturnedBaseHash_resolvesStandardTruthfully() = runBlocking {
        val repository = repository(
            privilege = freePrivilege(
                mapOf(
                    AudioQuality.Standard to BASE_HASH,
                    AudioQuality.HighQuality to HQ_HASH,
                ),
            ),
            source = source(hash = BASE_HASH.uppercase(), bitRate = 128_000, extName = "mp3"),
        )

        val result = repository.resolve(request(AudioQuality.HighQuality)) as RemotePlaybackSourceResult.Success

        assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
    }

    @Test
    fun completeProviderWriteTupleSurvivesSuccessfulSourceProjection() = runBlocking {
        val result = repository(
            privilege = freePrivilege(mapOf(AudioQuality.Standard to BASE_HASH)),
            source = source(
                hash = BASE_HASH.uppercase(),
                timeLength = 210_000L,
                fileSize = 12_345_678L,
                bitRate = 320_000,
            ),
        ).resolve(request()) as RemotePlaybackSourceResult.Success

        assertEquals(BASE_HASH.uppercase(), result.source.favoriteWriteMetadata?.providerHash)
        assertEquals(210_000L, result.source.favoriteWriteMetadata?.timelenMs)
        assertEquals(12_345_678L, result.source.favoriteWriteMetadata?.sizeBytes)
        assertEquals(320_000, result.source.favoriteWriteMetadata?.providerBitrate)
    }

    @Test
    fun incompleteOrInvalidProviderWriteTupleNeverSynthesizesFavoriteMetadata() = runBlocking {
        listOf(
            source(hash = null),
            source(hash = "   "),
            source(timeLength = null),
            source(timeLength = -1L),
            source(fileSize = null),
            source(fileSize = 0L),
            source(bitRate = null),
            source(bitRate = -1),
        ).forEach { evidence ->
            val result = repository(
                privilege = freePrivilege(emptyMap()),
                source = evidence,
            ).resolve(request()) as RemotePlaybackSourceResult.Success

            assertNull(result.source.favoriteWriteMetadata)
        }
    }

    @Test
    fun requestedSqOrHiResFallbackTo128_doesNotEchoRequestedQuality() = runBlocking {
        listOf(AudioQuality.SuperQuality, AudioQuality.HiRes).forEach { requested ->
            val result = repository(
                privilege = freePrivilege(mapOf(AudioQuality.Standard to BASE_HASH)),
                source = source(hash = BASE_HASH, bitRate = 128_000, extName = "mp3"),
            ).resolve(request(requested)) as RemotePlaybackSourceResult.Success

            assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
        }
    }

    @Test
    fun unprovableFlacResult_keepsResolvedQualityUnknown() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(hash = null, bitRate = 800_000, extName = "flac"),
        ).resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Success

        assertNull(result.source.resolvedQuality)
    }

    @Test
    fun uriSelection_skipsInvalidPrimaryThenPreservesVerifiedHttpCdns() = runBlocking {
        listOf(
            "fsandroid.kugou.com",
            "fsmobile.tx.kugou.com",
            "fsandroid.tx.kugou.com",
            "fsmobile.kugou.com",
            "fs.youthandroid2.kugou.com",
            "fs.youthandroid.kugou.com",
        ).forEach { host ->
            val result = repository(
                privilege = freePrivilege(emptyMap()),
                source = source(
                    urls = listOf("not a uri", "http://$host/path/song.mp3?x=1&quality=standard"),
                    backupUrls = listOf("https://backup.example/song.mp3"),
                ),
            ).resolve(request()) as RemotePlaybackSourceResult.Success

            assertEquals("http://$host/path/song.mp3?x=1&quality=standard", result.source.uri)
        }
    }

    @Test
    fun uriSelection_fallsBackToBackupAndPreservesHttps() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(urls = emptyList(), backupUrls = listOf("https://cdn.example/song.mp3")),
        ).resolve(request()) as RemotePlaybackSourceResult.Success

        assertEquals("https://cdn.example/song.mp3", result.source.uri)
    }

    @Test
    fun unknownHttpHost_isRejectedRatherThanGloballyUpgraded() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(urls = listOf("http://unknown.example/song.mp3")),
        ).resolve(request()) as RemotePlaybackSourceResult.Failure

        assertTrue(result.failure is RemotePlaybackSourceFailure.InvalidSource)
    }

    @Test
    fun httpHostAllowlist_remainsExactAndRejectsLookalikesAndIpLiteral() = runBlocking {
        listOf(
            "unknown.kugou.com",
            "fsandroid.tx.kugou.com.evil.example",
            "fsmobile.kugou.com.evil.example",
            "evil-fsandroid.tx.kugou.com",
            "127.0.0.1",
        ).forEach { host ->
            val result = repository(
                privilege = freePrivilege(emptyMap()),
                source = source(urls = listOf("http://$host/path/song.mp3?x=1")),
            ).resolve(request()) as RemotePlaybackSourceResult.Failure

            assertTrue("Expected InvalidSource for HTTP host $host", result.failure is RemotePlaybackSourceFailure.InvalidSource)
        }
    }

    @Test
    fun httpHostAllowlist_matchingRemainsCaseInsensitive() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(urls = listOf("http://FSANDROID.TX.KUGOU.COM/path/song.mp3?x=1")),
        ).resolve(request()) as RemotePlaybackSourceResult.Success

        assertEquals("http://FSANDROID.TX.KUGOU.COM/path/song.mp3?x=1", result.source.uri)
    }

    @Test
    fun noSourceCandidates_mapsSourceMissing() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(urls = emptyList(), backupUrls = emptyList()),
        ).resolve(request()) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.SourceMissing, result.failure)
    }

    @Test
    fun staleLocalUnavailableDoesNotPreblockFreshProviderFreeSource() = runBlocking {
        var privilegeCalls = 0
        var anonymousCalls = 0
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                privilegeCalls++
                RemoteDataResult.Success(freePrivilege(emptyMap()))
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls++
                RemoteDataResult.Success(source())
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                error("Fresh Provider Free must not be overridden by stale local metadata")
            },
        )

        val result = repository.resolve(
            request().copy(playbackAccess = PlaybackAccess.Unavailable("stale catalog metadata")),
        )

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(1, privilegeCalls)
        assertEquals(1, anonymousCalls)
    }

    @Test
    fun deviceValidation20028_isNotAuthOrPlaybackAccess() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(status = 2, errcode = 20028, error = "本次请求需要验证", urls = emptyList()),
        ).resolve(request()) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.DeviceValidationRequired, result.failure)
        assertTrue(result.failure !is RemotePlaybackSourceFailure.AuthRequired)
    }

    @Test
    fun badHash35104_mapsSourceMissing() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(status = 0, errorCode = 35104, error = "Hash not found", urls = emptyList()),
        ).resolve(request()) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.SourceMissing, result.failure)
    }

    @Test
    fun illegalKey_mapsProtocolFailureNotEntitlement() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(status = 0, error = "illegal key", urls = emptyList()),
        ).resolve(request()) as RemotePlaybackSourceResult.Failure

        assertTrue(result.failure is RemotePlaybackSourceFailure.ProtocolFailure)
    }

    @Test
    fun vipPrivilege_mapsVipRequiredWithoutInventingUnavailable() = runBlocking {
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(KugouPrivilegeEvidence(PlaybackAccess.VipRequired, emptyMap()))
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                error("Source data source must not be requested after positive VIP evidence.")
            },
        )

        val result = repository.resolve(request()) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.VipRequired, result.failure)
    }

    @Test
    fun vipRestrictedPath_usesAuthenticatedTrackerWhenAvailable_withoutMakingFreePathDependOnAuth() = runBlocking {
        var authenticatedCalls = 0
        val vipRepository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(KugouPrivilegeEvidence(PlaybackAccess.VipRequired, emptyMap()))
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                error("VIP path must not use anonymous source after positive restriction evidence.")
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { albumAudioId, albumId, _, _ ->
                assertEquals("tracker-12345", albumAudioId)
                assertEquals(if (authenticatedCalls == 0) "67890" else null, albumId)
                authenticatedCalls += 1
                KugouAuthenticatedTrackerDataResult.Success(source())
            },
        )

        assertTrue(vipRepository.resolve(request()) is RemotePlaybackSourceResult.Success)
        assertEquals(1, authenticatedCalls)

        val withoutAlbumId = request().let { request ->
            request.copy(
                identity = (request.identity as RemotePlaybackSourceIdentity.CanonicalCatalog).copy(albumId = null),
            )
        }
        assertTrue(vipRepository.resolve(withoutAlbumId) is RemotePlaybackSourceResult.Success)
        assertEquals(2, authenticatedCalls)

        val freeRepository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(freePrivilege(emptyMap())) },
            sourceDataSource = KugouSourceDataSource { _, _ -> RemoteDataResult.Success(source()) },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                error("Free playback must preserve the anonymous source path.")
            },
        )

        assertTrue(freeRepository.resolve(request()) is RemotePlaybackSourceResult.Success)
    }

    @Test
    fun payType1VipEvidence_routesExactlyOnceToAuthenticatedSourceAndForwardsIdentity() = runBlocking {
        var anonymousCalls = 0
        var authenticatedCalls = 0
        val request = request(AudioQuality.HighQuality)
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(
                    KugouPrivilegeEvidence(
                        playbackAccess = mapPlaybackAccess(status = 0, privilege = 10, failProcess = 12, payType = 1),
                        qualityHashes = emptyMap(),
                    ),
                )
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls += 1
                RemoteDataResult.Success(source())
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { albumAudioId, albumId, fileHash, requestedQuality ->
                authenticatedCalls += 1
                assertEquals(request.albumAudioId, albumAudioId)
                assertEquals(request.albumId, albumId)
                assertEquals(request.fileHash, fileHash)
                assertEquals(request.requestedQuality, requestedQuality)
                KugouAuthenticatedTrackerDataResult.Success(source())
            },
        )

        assertTrue(repository.resolve(request) is RemotePlaybackSourceResult.Success)
        assertEquals(1, authenticatedCalls)
        assertEquals(0, anonymousCalls)
    }

    @Test
    fun mixedQualityPhysicalFixture_selectsRequestedChildAccessAcrossAllFourQualities() = runBlocking {
        val privilege = mixedQualityPhysicalPrivilege()
        val expectations = listOf(
            Triple(AudioQuality.Standard, 1, 0),
            Triple(AudioQuality.HighQuality, 0, 1),
            Triple(AudioQuality.SuperQuality, 0, 1),
            Triple(AudioQuality.HiRes, 0, 1),
        )

        expectations.forEach { (quality, expectedAnonymous, expectedAuthenticated) ->
            var anonymousCalls = 0
            var authenticatedCalls = 0
            val repository = KugouRemotePlaybackSourceRepository(
                privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
                sourceDataSource = KugouSourceDataSource { _, _ ->
                    anonymousCalls += 1
                    RemoteDataResult.Success(source())
                },
                authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                    authenticatedCalls += 1
                    KugouAuthenticatedTrackerDataResult.Success(source())
                },
            )

            assertTrue(repository.resolve(request(quality)) is RemotePlaybackSourceResult.Success)
            assertEquals("anonymous calls for $quality", expectedAnonymous, anonymousCalls)
            assertEquals("authenticated calls for $quality", expectedAuthenticated, authenticatedCalls)
        }
    }

    @Test
    fun mixedQualityHiRes_routesExactlyOnceToAuthenticatedSourceAndForwardsIdentity() = runBlocking {
        var anonymousCalls = 0
        var authenticatedCalls = 0
        val request = request(AudioQuality.HiRes)
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(mixedQualityPhysicalPrivilege())
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls += 1
                RemoteDataResult.Success(source())
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { albumAudioId, albumId, fileHash, requestedQuality ->
                authenticatedCalls += 1
                assertEquals(request.albumAudioId, albumAudioId)
                assertEquals(request.albumId, albumId)
                assertEquals(HIRES_HASH, fileHash)
                assertEquals(request.requestedQuality, requestedQuality)
                KugouAuthenticatedTrackerDataResult.Success(source())
            },
        )

        assertTrue(repository.resolve(request) is RemotePlaybackSourceResult.Success)
        assertEquals(1, authenticatedCalls)
        assertEquals(0, anonymousCalls)
    }

    @Test
    fun requestedChildRestricted_overridesFreeTopAccess() = runBlocking {
        val counts = routeCounts(
            privilege = parsedPrivilege(
                topStatus = 1,
                topPrivilege = 0,
                topFailProcess = 0,
                topPayType = 0,
                relatedGoods = listOf(relatedGood("high", HIRES_HASH, 0, 10, 12, 3)),
            ),
            quality = AudioQuality.HiRes,
        )

        assertEquals(RouteCounts(anonymous = 0, authenticated = 1), counts)
    }

    @Test
    fun requestedChildFree_overridesRestrictedTopAccess() = runBlocking {
        val counts = routeCounts(
            privilege = parsedPrivilege(
                topStatus = 0,
                topPrivilege = 10,
                topFailProcess = 12,
                topPayType = 3,
                relatedGoods = listOf(relatedGood("high", HIRES_HASH, 1, 0, 0, 0)),
            ),
            quality = AudioQuality.HiRes,
        )

        assertEquals(RouteCounts(anonymous = 1, authenticated = 0), counts)
    }

    @Test
    fun freshProviderFreeOverridesStaleLocalVipRequired() = runBlocking {
        var anonymousCalls = 0
        var authenticatedCalls = 0
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(freePrivilege(emptyMap()))
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls++
                RemoteDataResult.Success(source())
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                authenticatedCalls++
                KugouAuthenticatedTrackerDataResult.Success(source())
            },
        )

        val result = repository.resolve(
            request().copy(playbackAccess = PlaybackAccess.VipRequired),
        )

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(1, anonymousCalls)
        assertEquals(0, authenticatedCalls)
    }

    @Test
    fun requestedChildAbsent_fallsBackToTopAccess() = runBlocking {
        val counts = routeCounts(
            privilege = parsedPrivilege(
                topStatus = 0,
                topPrivilege = 10,
                topFailProcess = 12,
                topPayType = 3,
                relatedGoods = listOf(relatedGood("320", HQ_HASH, 1, 0, 0, 0)),
                topQuality = "high",
                topHash = HIRES_HASH,
            ),
            quality = AudioQuality.HiRes,
        )

        assertEquals(RouteCounts(anonymous = 0, authenticated = 1), counts)
    }

    @Test
    fun unrelatedConflictingChild_isIgnoredForRequestedQuality() = runBlocking {
        val counts = routeCounts(
            privilege = parsedPrivilege(
                topStatus = 1,
                topPrivilege = 0,
                topFailProcess = 0,
                topPayType = 0,
                relatedGoods = listOf(relatedGood("320", HQ_HASH, 0, 10, 12, 3)),
                topQuality = "high",
                topHash = HIRES_HASH,
            ),
            quality = AudioQuality.HiRes,
        )

        assertEquals(RouteCounts(anonymous = 1, authenticated = 0), counts)
    }

    @Test
    fun duplicateRequestedQuality_firstProviderOrderChildWins() = runBlocking {
        val counts = routeCounts(
            privilege = parsedPrivilege(
                topStatus = 0,
                topPrivilege = 10,
                topFailProcess = 12,
                topPayType = 3,
                relatedGoods = listOf(
                    relatedGood("high", HIRES_HASH, 1, 0, 0, 0),
                    relatedGood("high", HIRES_HASH, 0, 10, 12, 3),
                ),
            ),
            quality = AudioQuality.HiRes,
        )

        assertEquals(RouteCounts(anonymous = 1, authenticated = 0), counts)
    }

    @Test
    fun restrictedPlaybackWithUnavailableHydrationFailsClosedBeforeAuthenticatedTracker() = runBlocking {
        var authenticatedCalls = 0
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(KugouPrivilegeEvidence(PlaybackAccess.VipRequired, emptyMap()))
            },
            sourceDataSource = KugouSourceDataSource { _, _ -> error("Restricted playback must not use anonymous source.") },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                authenticatedCalls += 1
                KugouAuthenticatedTrackerDataResult.Success(source())
            },
        )

        val missingAlbumAudioId = request().let { request ->
            request.copy(
                identity = (request.identity as RemotePlaybackSourceIdentity.CanonicalCatalog).copy(albumAudioId = null),
                playbackAccess = PlaybackAccess.VipRequired,
            )
        }
        val result = repository.resolve(missingAlbumAudioId) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.InvalidResponse, result.failure)
        assertEquals(0, authenticatedCalls)
    }

    @Test
    fun authenticatedTrackerReauthAndStaleFailures_doNotBecomeNetworkErrors() = runBlocking {
        listOf(
            KugouAuthenticatedTrackerFailure.ReAuthRequired(AuthFailure.SessionExpired),
            KugouAuthenticatedTrackerFailure.StaleSession,
        ).forEach { authFailure ->
            val repository = KugouRemotePlaybackSourceRepository(
                privilegeDataSource = KugouPrivilegeDataSource {
                    RemoteDataResult.Success(KugouPrivilegeEvidence(PlaybackAccess.VipRequired, emptyMap()))
                },
                sourceDataSource = KugouSourceDataSource { _, _ ->
                    error("Restricted playback must not use anonymous source.")
                },
                authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                    KugouAuthenticatedTrackerDataResult.Failure(authFailure)
                },
            )

            val result = repository.resolve(request()) as RemotePlaybackSourceResult.Failure
            assertEquals(RemotePlaybackSourceFailure.AuthRequired, result.failure)
        }
    }

    @Test
    fun privilegeTransportFailure_remainsStructuredTransportFailure() = runBlocking {
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Failure(RemoteDataError.Timeout) },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                error("Source data source must not run after transport failure.")
            },
        )

        val result = repository.resolve(request()) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.Transport(RemoteDataError.Timeout), result.failure)
    }

    @Test
    fun missingFileHash_isRejectedBelowPlaybackLayer() = runBlocking {
        val result = repository(
            privilege = freePrivilege(emptyMap()),
            source = source(),
        ).resolve(request().copy(fileHash = null)) as RemotePlaybackSourceResult.Failure

        assertEquals(RemotePlaybackSourceFailure.SourceMissing, result.failure)
    }

    @Test
    fun unknownQualityIsRejectedBeforeAnyProviderRequest() = runBlocking {
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                error("Privilege data source must not receive an Unknown quality request.")
            },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                error("Source data source must not receive an Unknown quality request.")
            },
        )

        val result = repository.resolve(request(AudioQuality.Unknown)) as RemotePlaybackSourceResult.Failure

        assertTrue(result.failure is RemotePlaybackSourceFailure.InvalidSource)
    }

    @Test
    fun auditExactManualHiResMustNotSilentlyDowngradeToHqBeforeSourceAttempt() = runBlocking {
        val calls = mutableListOf<AudioQuality?>()
        val repo = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(freePrivilege(mapOf(AudioQuality.HighQuality to HQ_HASH)))
            },
            sourceDataSource = KugouSourceDataSource { _, quality ->
                calls += quality
                RemoteDataResult.Success(source(hash = HQ_HASH))
            },
        )
        val result = repo.resolve(request(AudioQuality.HiRes).copy(qualityIntent = RemotePlaybackQualityIntent.EXACT_MANUAL))
        assertEquals(RemotePlaybackSourceFailure.SourceMissing, (result as RemotePlaybackSourceResult.Failure).failure)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun auditPreferenceHiResSourceMissingMustTryNextAuthorizedSqRendition() = runBlocking {
        val calls = mutableListOf<Pair<AudioQuality?, String>>()
        val privilege = freePrivilege(mapOf(
            AudioQuality.HiRes to HIRES_HASH,
            AudioQuality.SuperQuality to SUPER_HASH,
        ))
        val repo = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
            sourceDataSource = KugouSourceDataSource { hash, quality ->
                calls += quality to hash
                if (quality == AudioQuality.HiRes) RemoteDataResult.Success(
                    source(status = 0, errorCode = 35104, urls = emptyList()),
                ) else RemoteDataResult.Success(source(hash = SUPER_HASH))
            },
        )
        val result = repo.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Success
        assertEquals(listOf(AudioQuality.HiRes to HIRES_HASH, AudioQuality.SuperQuality to SUPER_HASH), calls)
        assertEquals(AudioQuality.SuperQuality, result.source.resolvedQuality)
    }

    @Test
    fun preferenceNetworkFailureDoesNotDowngrade() = runBlocking {
        val calls = mutableListOf<AudioQuality?>()
        val privilege = freePrivilege(mapOf(AudioQuality.HiRes to HIRES_HASH, AudioQuality.SuperQuality to SUPER_HASH))
        val repo = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
            sourceDataSource = KugouSourceDataSource { _, quality ->
                calls += quality
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
        )
        val result = repo.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Failure
        assertEquals(RemotePlaybackSourceFailure.Transport(RemoteDataError.Network), result.failure)
        assertEquals(listOf(AudioQuality.HiRes), calls)
    }

    @Test
    fun identityHydrationSourceMissingMustNotDowngradePreference() = runBlocking {
        var hydrationCalls = 0
        var sourceCalls = 0
        val repo = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(KugouPrivilegeEvidence(
                    PlaybackAccess.VipRequired,
                    mapOf(AudioQuality.HiRes to HIRES_HASH, AudioQuality.SuperQuality to SUPER_HASH),
                ))
            },
            sourceDataSource = KugouSourceDataSource { _, _ -> error("No anonymous fallback") },
            authenticatedSourceDataSource = object : KugouAuthenticatedSourceDataSource {
                override suspend fun fetch(albumAudioId: String, albumId: String?, fileHash: String, requestedQuality: AudioQuality?): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> {
                    sourceCalls++
                    return KugouAuthenticatedTrackerDataResult.Success(source(hash = SUPER_HASH))
                }
                override suspend fun fetchHydrated(lookup: KugouAudioIdentityLookup, fileHash: String, requestedQuality: AudioQuality?): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> {
                    hydrationCalls++
                    return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.IdentityHydrationSourceMissing)
                }
            },
        )
        val requested = request(AudioQuality.HiRes).let { original ->
            original.copy(
                identity = (original.identity as RemotePlaybackSourceIdentity.CanonicalCatalog).copy(albumAudioId = null),
                playbackAccess = PlaybackAccess.VipRequired,
            )
        }
        val result = repo.resolve(requested) as RemotePlaybackSourceResult.Failure
        assertEquals(RemotePlaybackSourceFailure.InvalidResponse, result.failure)
        assertEquals(1, hydrationCalls)
        assertEquals(0, sourceCalls)
    }

    @Test
    fun providerBuyRestriction_remainsDistinctFromGenericAccessDeniedAndCanEnterPersonalCloudFallback() = runBlocking {
        val repo = repository(
            privilege = freePrivilege(mapOf(AudioQuality.Standard to BASE_HASH)),
            source = source(
                status = 2,
                urls = emptyList(),
                failProcess = listOf("buy"),
            ),
        )

        val result = repo.resolve(request(AudioQuality.Standard)) as RemotePlaybackSourceResult.Failure

        assertTrue(
            "Provider BUY/PKG is catalog-source unavailability, not a generic account AccessDenied.",
            result.failure.isAutomaticCloudFallbackEligibleR1(),
        )
        assertFalse(result.failure == RemotePlaybackSourceFailure.AccessDenied)
    }

    private fun repository(
        privilege: KugouPrivilegeEvidence,
        source: KugouSourceEvidence,
    ) = KugouRemotePlaybackSourceRepository(
        privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
        sourceDataSource = KugouSourceDataSource { _, _ -> RemoteDataResult.Success(source) },
    )

    private fun repositoryWithProductionAnonymousTransport(callFactory: Call.Factory) =
        KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(freePrivilege(emptyMap())) },
            sourceDataSource = KugouSourceRemoteDataSource(
                httpClient = KugouHttpClient(callFactory),
                requestFactory = KugouSourceRequestFactory(
                    context = KugouAnonymousContext(
                        mid = "0123456789abcdef0123456789abcdef",
                        uuid = "-",
                        dfid = "-",
                        userId = "0",
                    ),
                    clockSeconds = { 1_700_000_000L },
                ),
            ),
        )

    private fun freePrivilege(hashes: Map<AudioQuality, String>) = KugouPrivilegeEvidence(
        playbackAccess = PlaybackAccess.Free,
        qualityHashes = hashes.mapValues { (_, hash) -> hash.lowercase() },
    )

    private fun mixedQualityPhysicalPrivilege(): KugouPrivilegeEvidence = parsedPrivilege(
        topStatus = 1,
        topPrivilege = 8,
        topFailProcess = 0,
        topPayType = 0,
        relatedGoods = listOf(
            relatedGood("128", BASE_HASH, 1, 8, 0, 0),
            relatedGood("320", HQ_HASH, 0, 10, 12, 3),
            relatedGood("flac", SUPER_HASH, 0, 10, 12, 3),
            relatedGood("high", HIRES_HASH, 0, 10, 12, 3),
        ),
    )

    private fun parsedPrivilege(
        topStatus: Int,
        topPrivilege: Int,
        topFailProcess: Int,
        topPayType: Int,
        relatedGoods: List<String>,
        topQuality: String = "128",
        topHash: String = BASE_HASH,
    ): KugouPrivilegeEvidence {
        val related = relatedGoods.joinToString(prefix = "[", postfix = "]")
        val body = """{"status":1,"error_code":0,"data":[{"hash":"${topHash.uppercase()}","quality":"$topQuality","status":$topStatus,"privilege":$topPrivilege,"fail_process":$topFailProcess,"pay_type":$topPayType,"relate_goods":$related}]}"""
        return (KugouPrivilegeResponseParser().parse(body) as RemoteDataResult.Success<KugouPrivilegeEvidence>).value
    }

    private fun relatedGood(
        quality: String,
        hash: String,
        status: Int,
        privilege: Int,
        failProcess: Int,
        payType: Int,
    ): String = """{"quality":"$quality","hash":"${hash.uppercase()}","status":$status,"privilege":$privilege,"fail_process":$failProcess,"pay_type":$payType}"""

    private suspend fun routeCounts(
        privilege: KugouPrivilegeEvidence,
        quality: AudioQuality,
    ): RouteCounts {
        var anonymousCalls = 0
        var authenticatedCalls = 0
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls += 1
                RemoteDataResult.Success(source())
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ ->
                authenticatedCalls += 1
                KugouAuthenticatedTrackerDataResult.Success(source())
            },
        )

        assertTrue(repository.resolve(request(quality)) is RemotePlaybackSourceResult.Success)
        return RouteCounts(anonymous = anonymousCalls, authenticated = authenticatedCalls)
    }

    private data class RouteCounts(
        val anonymous: Int,
        val authenticated: Int,
    )

    private fun request(quality: AudioQuality? = AudioQuality.Standard) = RemotePlaybackSourceRequest(
        catalogRef = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = "12345",
        ),
        fileHash = BASE_HASH,
        playbackAccess = PlaybackAccess.Unresolved,
        requestedQuality = quality,
        albumAudioId = "tracker-12345",
        albumId = "67890",
    )

    private fun source(
        status: Int = 1,
        errcode: Int? = null,
        errorCode: Int? = null,
        error: String? = null,
        urls: List<String> = listOf("https://cdn.example/song.mp3"),
        backupUrls: List<String> = emptyList(),
        extName: String? = "mp3",
        bitRate: Int? = 128_000,
        hash: String? = BASE_HASH,
        timeLength: Long? = 60,
        fileSize: Long? = 1_000_000,
        failProcess: List<String> = emptyList(),
    ) = KugouSourceEvidence(
        status = status,
        errcode = errcode,
        errorCode = errorCode,
        error = error,
        urls = urls,
        backupUrls = backupUrls,
        extName = extName,
        timeLength = timeLength,
        bitRate = bitRate,
        fileSize = fileSize,
        hash = hash,
        privilegeStatus = null,
        qualityMarker = null,
        failProcess = failProcess,
    )

    private companion object {
        const val BASE_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HQ_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val SUPER_HASH = "cccccccccccccccccccccccccccccccc"
        const val HIRES_HASH = "dddddddddddddddddddddddddddddddd"
        const val SOURCE_SUCCESS_BODY = """{"status":1,"errcode":0,"url":["https://cdn.example/song.mp3"],"extName":"mp3","bitRate":128000,"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","fail_process":[]}"""
    }
}

private class ImmediateSuccessCallFactory(
    private val body: String,
) : Call.Factory {
    val newCallCount = AtomicInteger()
    val enqueueCount = AtomicInteger()

    override fun newCall(request: Request): Call {
        newCallCount.incrementAndGet()
        return ImmediateSuccessCall(request, body, enqueueCount)
    }
}

private class ImmediateSuccessCall(
    private val providerRequest: Request,
    private val body: String,
    private val enqueueCount: AtomicInteger,
) : Call {
    private val cancelled = AtomicBoolean(false)
    private val executed = AtomicBoolean(false)

    override fun request(): Request = providerRequest
    override fun execute(): Response = error("Synchronous execution is forbidden")
    override fun enqueue(responseCallback: Callback) {
        executed.set(true)
        enqueueCount.incrementAndGet()
        responseCallback.onResponse(
            this,
            Response.Builder()
                .request(providerRequest)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody())
                .build(),
        )
    }
    override fun cancel() { cancelled.set(true) }
    override fun isExecuted(): Boolean = executed.get()
    override fun isCanceled(): Boolean = cancelled.get()
    override fun timeout(): Timeout = Timeout.NONE
    override fun addEventListener(eventListener: EventListener) = Unit
    override fun <T : Any> tag(type: KClass<T>): T? = null
    override fun <T> tag(type: Class<out T>): T? = null
    override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
    override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
    public override fun clone(): Call = ImmediateSuccessCall(providerRequest, body, enqueueCount)
}
