package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.AuthTransitionRevision
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.LiteRegistrationAuthRecoveryCause
import com.wenking.samoyedmusic.feature.account.auth.LiteRegistrationAuthRecoveryReceipt
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.playback.playbackServiceRegisteredLiteDeviceAuthority
import com.wenking.samoyedmusic.playback.isAutomaticCloudFallbackEligibleR1
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KugouLiteUnifiedPlaybackSourceRepositoryTest {
    @Test fun devicePreparationLetsPaidSourceFailureReachExistingCloudEligibility() = runBlocking {
        var registered = false
        var preparations = 0
        var freeCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                RemotePlaybackSourceResult.Failure(
                    if (registered) RemotePlaybackSourceFailure.VipRequired
                    else RemotePlaybackSourceFailure.DeviceValidationRequired,
                )
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.MissingContentAuthorization) },
            shortVip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            prepareLiteDevice = { preparations++; registered = true },
        )

        val result = repository.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Failure
        assertEquals(RemotePlaybackSourceFailure.CatalogRestricted, result.failure)
        assertTrue(result.failure.isAutomaticCloudFallbackEligibleR1())
        assertEquals(1, preparations)
        assertEquals(2, freeCalls)
    }

    @Test fun firstLitePlaybackPreparesDeviceWithoutBlockingIndependentSourceFailure() = runBlocking {
        val calls = mutableListOf<String>()
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                calls += "free"
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
            },
            vip = {
                calls += "vip"
                LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(400))
            },
            prepareLiteDevice = {
                calls += "prepare"
                throw IllegalStateException("The device initialization failed locally")
            },
        )
        assertTrue(repository.resolve(request(AudioQuality.HiRes)) is RemotePlaybackSourceResult.Failure)
        assertEquals(listOf("vip", "free", "prepare"), calls)
    }

    @Test fun freeStandardRemainsIndependentOfTemporaryAuthAvailability() = runBlocking {
        var availability: String? = "A"
        var freeCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                availability = null
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard))
            },
            vip = { error("Free success must never call VIP") },
            sessionGeneration = { availability },
        )
        assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Success)
        assertEquals(1, freeCalls)
    }

    @Test fun highPreferenceFreeFallbackRemainsIndependentAfterAuthSessionChanges() = runBlocking {
        var generation = "A"
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard))
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            sessionGeneration = { generation },
        )
        val result = repository.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Success
        generation = "B"
        assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
        assertNull(result.source.guard)
    }

    @Test fun oldOccurrenceCannotBorrowSameAccountReloginForShort() = runBlocking {
        val first = authContext("same-user", 10, dfid = "dfid-old")
        val relogin = authContext("same-user", 12, dfid = "dfid-old")
        var current: AuthenticatedRequestContext? = first
        var revision = 100L
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                current = null
                revision++
                current = relogin
                revision++
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = { error("Standard occurrence must not use high resolver") },
            shortVip = {
                shortCalls++
                vipSuccess(AudioQuality.Standard)
            },
            authenticatedContext = { current },
            authAuthorityRevision = { revision },
            authenticatedAttempt = { true },
        )

        assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Failure)
        assertEquals(0, shortCalls)
    }

    @Test fun placeholderVipDispatchBindsCapturedContextWithoutDevicePreparation() = runBlocking {
        val captured = authContext("vip-user", 10, dfid = "-")
        var preparations = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { error("VIP success must not enter Free") },
            vip = {
                assertSame(captured, it.expectedAuthContext)
                vipSuccess(AudioQuality.HiRes)
            },
            authenticatedContext = { captured },
            authAuthorityRevision = { 100L },
            prepareLiteDevice = { preparations++ },
        )
        assertTrue(repository.resolve(request(AudioQuality.HiRes)) is RemotePlaybackSourceResult.Success)
        assertEquals(0, preparations)
    }

    @Test fun registeredDeviceRebindContinuesShortWithSameSessionAndBoundContext() = runBlocking {
        val first = authContext("same-user", 20, dfid = "-")
        val rebound = authContext("same-user", 20, dfid = "registered-dfid")
        var current = first
        var revision = 200L
        var freeCalls = 0
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                RemotePlaybackSourceResult.Failure(
                    if (freeCalls == 1) RemotePlaybackSourceFailure.DeviceValidationRequired
                    else RemotePlaybackSourceFailure.SourceMissing,
                )
            },
            vip = { error("Standard must use Short") },
            shortVip = {
                shortCalls++
                assertSame(current, it.expectedAuthContext)
                if (shortCalls == 1) {
                    LiteVipSourceResult.Failure(LiteVipSourceFailure.DeviceValidationRequired)
                } else vipSuccess(AudioQuality.Standard)
            },
            authenticatedContext = { current },
            authAuthorityRevision = { revision },
            prepareLiteDeviceWithAuthority = { expected, awaitAuthRefresh ->
                assertFalse(awaitAuthRefresh)
                assertSame(first, expected?.context)
                current = rebound
                revision++
                LitePlaybackDevicePreparation(
                    deviceReady = true,
                    authenticatedAuthority = LitePlaybackAuthAuthority(rebound, revision),
                    causedRegistration = true,
                )
            },
        )
        assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Success)
        assertEquals(2, freeCalls)
        assertEquals(2, shortCalls)
    }

    @Test fun serviceRegisteredDeviceAuthorityUsesPublishedExecutorAndRejectsReplacementSession() {
        val expected = authContext("same-user", 20, dfid = "-")
        val raw = authContext("same-user", 20, dfid = "registered-dfid")
        val published = raw.copy(
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "published") },
        )
        assertNotEquals(raw, published)
        val authority = playbackServiceRegisteredLiteDeviceAuthority(expected, raw, published, 201L)
        assertSame(published, authority?.context)
        assertEquals(201L, authority?.revision)
        assertNull(
            playbackServiceRegisteredLiteDeviceAuthority(
                expected,
                raw,
                authContext("same-user", 22, dfid = "registered-dfid"),
                202L,
            ),
        )
        assertNull(
            playbackServiceRegisteredLiteDeviceAuthority(
                expected,
                raw,
                authContext("other-user", 20, dfid = "registered-dfid"),
                202L,
            ),
        )
    }

    @Test fun occurrenceOwned529RecoveryReceiptAcceptsRealTwoGenerationRestoreAndContinuesShort() = runBlocking {
        val first = authContext("same-user", 20, dfid = null)
        val refreshed = authContext("same-user", 22, dfid = "registered-dfid")
        var current: AuthenticatedRequestContext? = first
        var revision = 200L
        var freeCalls = 0
        var shortCalls = 0
        var prepareCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                if (freeCalls == 1) {
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
                } else {
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
                }
            },
            vip = { error("Standard occurrence must not use high resolver") },
            shortVip = {
                shortCalls++
                if (shortCalls == 1) {
                    LiteVipSourceResult.Failure(LiteVipSourceFailure.DeviceValidationRequired)
                } else {
                    vipSuccess(AudioQuality.Standard)
                }
            },
            authenticatedContext = { current },
            authAuthorityRevision = { revision },
            authenticatedAttempt = { true },
            prepareLiteDeviceWithAuthority = { _, awaitAuthRefresh ->
                prepareCalls++
                if (!awaitAuthRefresh) {
                    current = null
                    revision++
                    LitePlaybackDevicePreparation(deviceReady = true, causedRegistration = true)
                } else {
                    current = refreshed
                    revision++
                    LitePlaybackDevicePreparation(
                        deviceReady = true,
                        authenticatedAuthority = LitePlaybackAuthAuthority(
                            refreshed,
                            revision,
                            LiteRegistrationAuthRecoveryReceipt(
                                cause = LiteRegistrationAuthRecoveryCause(
                                    accountIdentity = first.accountIdentity,
                                    sourceGeneration = first.sessionGeneration,
                                    sourceRevision = AuthTransitionRevision(200L),
                                    registeredDfid = "registered-dfid",
                                    registrationAttemptId = 1L,
                                ),
                                recoveryOperationId = 1L,
                                recoveredContext = refreshed,
                                finalRevision = AuthTransitionRevision(revision),
                            ),
                        ),
                    )
                }
            },
        )

        assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Success)
        assertEquals(2, freeCalls)
        assertEquals(2, shortCalls)
        assertEquals(2, prepareCalls)
    }

    @Test fun shortTimeoutDoesNotBlockRequiredDevicePreparationAndFreeRetry() = runBlocking {
        var freeCalls = 0
        var prepares = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                if (freeCalls == 1) {
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
                } else {
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource(
                            "https://fsandroid.kugou.com/free-after-529.mp3",
                            AudioQuality.Standard,
                        ),
                    )
                }
            },
            vip = { error("Standard occurrence must not use high resolver") },
            shortVip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.Timeout) },
            prepareLiteDevice = { prepares++ },
        )
        assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Success)
        assertEquals(1, prepares)
        assertEquals(2, freeCalls)
    }

    @Test fun freeHttp400ProviderFailureStillAllowsIndependentShort() = runBlocking {
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(
                    RemotePlaybackSourceFailure.Transport(
                        RemoteDataError.ProviderFailure(400, "lite_free_http"),
                    ),
                )
            },
            vip = { error("Standard occurrence must not use high resolver") },
            shortVip = { shortCalls++; vipSuccess(AudioQuality.Standard) },
        )
        assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Success)
        assertEquals(1, shortCalls)
    }

    @Test fun anonymousHighPreferenceFreeFallbackRemainsDeviceIndependent() = runBlocking {
        var generation = "anonymous"
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard))
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut) },
            sessionGeneration = { generation },
            authenticatedAttempt = { false },
        )
        val free = repository.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Success
        generation = "new-account"
        assertEquals(AudioQuality.Standard, free.source.resolvedQuality)
        assertNull(free.source.guard)
    }

    @Test fun freeNetworkFailureDoesNotSuppressIndependentAuthorizedShort() = runBlocking {
        val freeError = RemotePlaybackSourceFailure.Transport(com.wenking.samoyedmusic.core.remote.RemoteDataError.Network)
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { RemotePlaybackSourceResult.Failure(freeError) },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            shortVip = {
                shortCalls++
                vipSuccess(AudioQuality.Standard)
            },
        )
        val result = repository.resolve(request(AudioQuality.HiRes))
        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertEquals(1, shortCalls)
    }

    @Test fun standardFreeNetworkAndTimeoutMayTryIndependentShortButSharedDenialsStayTerminal() = runBlocking {
        for (failure in listOf(
            RemotePlaybackSourceFailure.Transport(com.wenking.samoyedmusic.core.remote.RemoteDataError.Network),
            RemotePlaybackSourceFailure.Transport(com.wenking.samoyedmusic.core.remote.RemoteDataError.Timeout),
        )) {
            var shortCalls = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository { RemotePlaybackSourceResult.Failure(failure) },
                vip = { error("Standard must use exact Short, not high privilege resolver") },
                shortVip = { shortCalls++; vipSuccess(AudioQuality.Standard) },
            )
            assertTrue(repository.resolve(request(AudioQuality.Standard)) is RemotePlaybackSourceResult.Success)
            assertEquals(1, shortCalls)
        }
        for (failure in listOf(
            RemotePlaybackSourceFailure.Transport(com.wenking.samoyedmusic.core.remote.RemoteDataError.RateLimited),
            RemotePlaybackSourceFailure.AccessDenied,
            RemotePlaybackSourceFailure.AuthRequired,
        )) {
            var shortCalls = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository { RemotePlaybackSourceResult.Failure(failure) },
                vip = { error("Terminal shared denial must not enter privilege resolver") },
                shortVip = { shortCalls++; vipSuccess(AudioQuality.Standard) },
            )
            assertEquals(RemotePlaybackSourceResult.Failure(failure), repository.resolve(request(AudioQuality.Standard)))
            assertEquals(0, shortCalls)
        }
    }

    @Test fun standardMissingFreeDfidStillLetsAuthenticatedProviderDecide() = runBlocking {
        var attempts = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
            },
            vip = { error("Short path should handle authenticated Standard") },
            shortVip = {
                attempts++
                assertEquals(AudioQuality.Standard, it.playback.requestedQuality)
                vipSuccess(AudioQuality.Standard)
            },
        )
        val result = repository.resolve(request(AudioQuality.Standard))
        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertEquals(1, attempts)
    }

    @Test fun knownVipStandardInvalidFreeResponseMayEnterAuthenticatedShortPath() = runBlocking {
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
            },
            vip = { error("Known VIP Standard must use the authenticated short path") },
            shortVip = {
                shortCalls++
                vipSuccess(AudioQuality.Standard)
            },
        )
        assertTrue(
            repository.resolve(
                request(AudioQuality.Standard, access = PlaybackAccess.VipRequired),
            ) is RemotePlaybackSourceResult.Success,
        )
        assertEquals(1, shortCalls)
    }

    @Test fun nonVipStandardInvalidFreeResponseMayTryIndependentShort() = runBlocking {
        for (access in listOf(PlaybackAccess.Free, PlaybackAccess.Unresolved)) {
            var shortCalls = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository {
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
                },
                vip = { error("Malformed Free response must not authorize high resolver") },
                shortVip = {
                    shortCalls++
                    vipSuccess(AudioQuality.Standard)
                },
            )
            assertTrue(repository.resolve(request(AudioQuality.Standard, access = access)) is RemotePlaybackSourceResult.Success)
            assertEquals(1, shortCalls)
        }
    }

    @Test fun unresolvedStandardResourceRedirectEntersAuthenticatedShortPath() = runBlocking {
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.ResourceRedirect)
            },
            vip = { error("Resource redirect should use authenticated short path when available") },
            shortVip = {
                assertFalse(it.allowProviderFreeListenAuthorization)
                shortCalls++
                vipSuccess(AudioQuality.Standard)
            },
        )

        assertTrue(
            repository.resolve(
                request(AudioQuality.Standard, access = PlaybackAccess.Unresolved),
            ) is RemotePlaybackSourceResult.Success,
        )
        assertEquals(1, shortCalls)
    }

    @Test fun providerFreeListenSignalAloneEnablesPerSongFreeAuthorizationMode() = runBlocking {
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired)
            },
            vip = { error("FreeListen signal should use the authenticated per-song short path") },
            shortVip = {
                shortCalls++
                assertTrue(it.allowProviderFreeListenAuthorization)
                vipSuccess(AudioQuality.Standard)
            },
        )
        assertTrue(
            repository.resolve(
                request(AudioQuality.Standard, access = PlaybackAccess.Unresolved),
            ) is RemotePlaybackSourceResult.Success,
        )
        assertEquals(1, shortCalls)
    }

    @Test fun providerFreeListenOverridesStaleLocalVipRequiredLabel() = runBlocking {
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired)
            },
            vip = { error("Provider FreeListen should use the authenticated short path") },
            shortVip = {
                shortCalls++
                assertTrue(it.allowProviderFreeListenAuthorization)
                vipSuccess(AudioQuality.Standard)
            },
        )

        assertTrue(
            repository.resolve(
                request(AudioQuality.Standard, access = PlaybackAccess.VipRequired),
            ) is RemotePlaybackSourceResult.Success,
        )
        assertEquals(1, shortCalls)
    }

    @Test fun vipLabelledStandardRedirectNeverUsesFreeListenAuthorizationMode() = runBlocking {
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.ResourceRedirect)
            },
            vip = { error("Standard redirect should remain on the exact short resolver") },
            shortVip = {
                shortCalls++
                assertFalse(it.allowProviderFreeListenAuthorization)
                vipSuccess(AudioQuality.Standard)
            },
        )
        assertTrue(
            repository.resolve(
                request(AudioQuality.Standard, access = PlaybackAccess.VipRequired),
            ) is RemotePlaybackSourceResult.Success,
        )
        assertEquals(1, shortCalls)
    }

    @Test fun accountSwitchDuringResourceRedirectCannotEnterShortPath() = runBlocking {
        var generation = "A"
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                generation = "B"
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.ResourceRedirect)
            },
            vip = { error("Stale redirect must not enter privilege resolver") },
            shortVip = {
                shortCalls++
                vipSuccess(AudioQuality.Standard)
            },
            sessionGeneration = { generation },
        )

        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired),
            repository.resolve(
                request(AudioQuality.Standard, access = PlaybackAccess.Unresolved),
            ),
        )
        assertEquals(0, shortCalls)
    }

    @Test fun finalShortAuthRateAndNetworkErrorsAreNotMaskedByHighSourceMissing() = runBlocking {
        val terminal = listOf(
            LiteVipSourceFailure.ReAuthRequired("expired"),
            LiteVipSourceFailure.RateLimited,
            LiteVipSourceFailure.Network,
            LiteVipSourceFailure.Timeout,
        )
        for (failure in terminal) {
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository {
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
                },
                vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
                shortVip = { LiteVipSourceResult.Failure(failure) },
            )
            assertEquals(
                RemotePlaybackSourceResult.Failure(failure.toRemoteFailure()),
                repository.resolve(request(AudioQuality.HiRes)),
            )
        }
    }
    @Test fun accountSwitchDuringFreeFallbackCannotCrossIntoShortOrPublishSource() = runBlocking {
        var generation = "A"
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                generation = "B"
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            shortVip = { shortCalls++; vipSuccess(AudioQuality.Standard) },
            sessionGeneration = { generation },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired),
            repository.resolve(request(AudioQuality.HiRes)),
        )
        assertEquals(0, shortCalls)
    }

    @Test fun accountSwitchDuringShortFallbackCannotPublishNewAccountSource() = runBlocking {
        var generation = "A"
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            shortVip = { generation = "B"; vipSuccess(AudioQuality.Standard) },
            sessionGeneration = { generation },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired),
            repository.resolve(request(AudioQuality.HiRes)),
        )
    }
    @Test fun highPreferenceHttp400MayPlayOnlyIndependentlyQualifiedFreeStandard() = runBlocking {
        var freeCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                assertEquals(AudioQuality.Standard, it.requestedQuality)
                RemotePlaybackSourceResult.Success(
                    RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard),
                )
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(400)) },
            shortVip = { error("HTTP400 cannot authorize short VIP playback") },
            sessionGeneration = { "session-current" },
        )
        val result = repository.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Success
        assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
        assertNull(result.source.guard)
        assertEquals(1, freeCalls)
    }

    @Test fun highHttp400AndFreeDeviceMissingStillTryIndependentAuthorizedStandardShort() = runBlocking {
        var attempts = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(400)) },
            shortVip = {
                attempts++
                assertEquals(AudioQuality.Standard, it.playback.requestedQuality)
                vipSuccess(AudioQuality.Standard)
            },
        )
        val result = repository.resolve(request(AudioQuality.HiRes))
        assertEquals(AudioQuality.Standard, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
        assertEquals(1, attempts)
    }

    @Test fun highExactManualHttp400DoesNotSilentlyDowngrade() = runBlocking {
        var freeCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard))
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(400)) },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(400).toRemoteFailure()),
            repository.resolve(request(AudioQuality.HiRes, RemotePlaybackQualityIntent.EXACT_MANUAL)),
        )
        assertEquals(0, freeCalls)
    }

    @Test fun http400AndMissingRegisteredFreeAuthorityCannotFakePlayableSource() = runBlocking {
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(400)) },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired),
            repository.resolve(request(AudioQuality.HiRes)),
        )
    }

    private val lite = KugouRemoteBinding(
        KugouBackendProvenance.Known(KugouBackend.LITE),
        KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
    )
    private val standard = lite.copy(provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD))
    private val hash = "0123456789abcdef0123456789abcdef"

    private fun request(
        quality: AudioQuality,
        intent: RemotePlaybackQualityIntent = RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK,
        binding: KugouRemoteBinding = lite,
        access: PlaybackAccess = PlaybackAccess.Unresolved,
    ) = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.KugouProviderNative("222", "444"),
        fileHash = hash,
        playbackAccess = access,
        requestedQuality = quality,
        qualityIntent = intent,
        remoteBinding = binding,
    )

    private fun vipSuccess(quality: AudioQuality): LiteVipSourceResult.Success =
        LiteVipSourceResult.Success(
            LiteVipResolvedSource(
                playable = RemotePlayableSource("https://fsandroid.kugou.com/quality.flac", quality),
                requestedQuality = AudioQuality.HiRes,
                effectiveQuality = quality,
                effectiveRenditionHash = hash,
                resolvedQuality = quality,
            ),
        )

    private fun authContext(
        user: String,
        generation: Long,
        dfid: String?,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation, KugouSessionNamespace.LITE),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", dfid, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
        sessionNamespace = KugouSessionNamespace.LITE,
    )

    @Test fun loggedOutStandardFreeUsesExistingDeviceSourceWithoutInvokingVip() = runBlocking {
        var vipCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { req ->
                assertEquals(AudioQuality.Standard, req.requestedQuality)
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard))
            },
            vip = { vipCalls++; LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut) },
        )
        val result = repository.resolve(request(AudioQuality.Standard))
        assertEquals(AudioQuality.Standard, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
        assertEquals(0, vipCalls)
    }

    @Test fun loggedInStandardFreeStillUsesExistingFreeSourceBeforeAuthenticatedVip() = runBlocking {
        var vipCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Success(
                    RemotePlayableSource(
                        "https://fsandroid.kugou.com/logged-in-free.mp3",
                        AudioQuality.Standard,
                    ),
                )
            },
            vip = {
                vipCalls++
                vipSuccess(AudioQuality.Standard)
            },
        )
        val result = repository.resolve(request(AudioQuality.Standard, access = PlaybackAccess.Free))
        assertEquals(
            "https://fsandroid.kugou.com/logged-in-free.mp3",
            (result as RemotePlaybackSourceResult.Success).source.uri,
        )
        assertEquals(0, vipCalls)
    }

    @Test fun debugShortPathIsUsedOnlyAfterRealFreeStandardFailsAndDoesNotInvokePrivilegeResolver() = runBlocking {
        val invoked = mutableListOf<String>()
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                invoked += "free"
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = {
                invoked += "privilege"
                error("Privilege v2 must stay isolated while the Standard short-path experiment is enabled")
            },
            shortVip = {
                invoked += "short"
                LiteVipSourceResult.Success(
                    LiteVipResolvedSource(
                        playable = RemotePlayableSource("https://fsandroid.kugou.com/short.mp3", AudioQuality.Standard),
                        requestedQuality = AudioQuality.Standard,
                        effectiveQuality = AudioQuality.Standard,
                        effectiveRenditionHash = hash,
                        resolvedQuality = AudioQuality.Standard,
                    ),
                )
            },
        )

        val result = repository.resolve(request(AudioQuality.Standard))
        assertEquals(listOf("free", "short"), invoked)
        assertEquals(
            "https://fsandroid.kugou.com/short.mp3",
            (result as RemotePlaybackSourceResult.Success).source.uri,
        )
    }


    @Test fun highPreferenceUsesAuthenticatedStandardOnlyAfterFreeMissing() = runBlocking {
        val calls = mutableListOf<String>()
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                calls += "free:${it.requestedQuality}"
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = {
                calls += "vip:${it.playback.requestedQuality}"
                LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable)
            },
            shortVip = {
                calls += "short:${it.playback.requestedQuality}"
                assertEquals(LiteVipQualityIntent.EXACT_MANUAL, it.qualityIntent)
                vipSuccess(AudioQuality.Standard)
            },
        )
        val result = repository.resolve(request(AudioQuality.HiRes))
        assertEquals(listOf("vip:HiRes", "free:Standard", "short:Standard"), calls)
        assertEquals(AudioQuality.Standard, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
    }

    @Test fun highPreferenceStandardAdmissionIncludesIndependentFormatFailure() = runBlocking {
        for (freeFailure in listOf(
            RemotePlaybackSourceFailure.SourceMissing,
            RemotePlaybackSourceFailure.VipRequired,
            RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
            RemotePlaybackSourceFailure.ResourceRedirect,
            RemotePlaybackSourceFailure.InvalidResponse,
        )) {
            var shortCalls = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository {
                    RemotePlaybackSourceResult.Failure(freeFailure)
                },
                vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
                shortVip = {
                    shortCalls++
                    assertEquals(AudioQuality.Standard, it.playback.requestedQuality)
                    assertEquals(LiteVipQualityIntent.EXACT_MANUAL, it.qualityIntent)
                    assertEquals(
                        freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                        it.allowProviderFreeListenAuthorization,
                    )
                    vipSuccess(AudioQuality.Standard)
                },
            )
            assertTrue(repository.resolve(request(AudioQuality.HiRes)) is RemotePlaybackSourceResult.Success)
            assertEquals(1, shortCalls)
        }
    }

    @Test fun highExactManualNeverAttemptsShortPathFallback() = runBlocking {
        var fallbackCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { fallbackCalls++; RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing) },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            shortVip = { fallbackCalls++; vipSuccess(AudioQuality.Standard) },
        )
        assertTrue(repository.resolve(request(AudioQuality.HiRes, RemotePlaybackQualityIntent.EXACT_MANUAL)) is RemotePlaybackSourceResult.Failure)
        assertEquals(0, fallbackCalls)
    }

    @Test fun highPreferenceNeverPromotesStaleOrMislabelledStandardSource() = runBlocking {
        for (result in listOf(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession),
            vipSuccess(AudioQuality.HighQuality),
        )) {
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository { RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing) },
                vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
                shortVip = { result },
            )
            assertTrue(repository.resolve(request(AudioQuality.HiRes)) is RemotePlaybackSourceResult.Failure)
        }
    }

    @Test fun loggedOutHighPreferenceFallsBackToRealFreeStandardOnly() = runBlocking {
        val invoked = mutableListOf<String>()
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { req ->
                invoked += "free:${req.requestedQuality}"
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard))
            },
            vip = { invoked += "vip:${it.playback.requestedQuality}"; LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut) },
        )
        val result = repository.resolve(request(AudioQuality.HiRes))
        assertEquals(listOf("vip:HiRes", "free:Standard"), invoked)
        assertEquals(AudioQuality.Standard, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
    }

    @Test fun entitledHighPreferenceConsumesStageASelectionWithoutFreeSource() = runBlocking {
        var freeCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { freeCalls++; RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing) },
            vip = {
                assertEquals(LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK, it.qualityIntent)
                vipSuccess(AudioQuality.SuperQuality)
            },
        )
        val result = repository.resolve(request(AudioQuality.HiRes))
        assertEquals(AudioQuality.SuperQuality, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
        assertEquals(0, freeCalls)
    }

    @Test fun exactManualHiResDeniedWithoutSilentQualityFallback() = runBlocking {
        var freeCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { freeCalls++; RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard)) },
            vip = {
                assertEquals(LiteVipQualityIntent.EXACT_MANUAL, it.qualityIntent)
                LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement)
            },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.VipRequired),
            repository.resolve(request(AudioQuality.HiRes, RemotePlaybackQualityIntent.EXACT_MANUAL)),
        )
        assertEquals(0, freeCalls)
    }

    @Test fun missingContentAuthorizationIsCatalogRestrictedButInsufficientEntitlementStaysVipRequired() {
        val missingContent = LiteVipSourceFailure.MissingContentAuthorization.toRemoteFailure()
        assertEquals(RemotePlaybackSourceFailure.CatalogRestricted, missingContent)
        assertTrue(missingContent.isAutomaticCloudFallbackEligibleR1())

        val insufficient = LiteVipSourceFailure.InsufficientEntitlement.toRemoteFailure()
        assertEquals(RemotePlaybackSourceFailure.VipRequired, insufficient)
        assertFalse(insufficient.isAutomaticCloudFallbackEligibleR1())
    }

    @Test fun unentitledPreferenceCannotBecomeSuccessWhenFreeStandardIsUnavailable() = runBlocking {
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement) },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.VipRequired),
            repository.resolve(request(AudioQuality.HiRes)),
        )
    }

    @Test fun unentitledPreferenceFallsBackToRealFreeStandardWhenAvailable() = runBlocking {
        val invoked = mutableListOf<String>()
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository { request ->
                invoked += "free:" + request.requestedQuality
                RemotePlaybackSourceResult.Success(
                    RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard),
                )
            },
            vip = {
                invoked += "vip:" + it.playback.requestedQuality
                LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement)
            },
        )

        val result = repository.resolve(request(AudioQuality.HiRes))

        assertEquals(listOf("vip:HiRes", "free:Standard"), invoked)
        assertEquals(
            AudioQuality.Standard,
            (result as RemotePlaybackSourceResult.Success).source.resolvedQuality,
        )
    }

    @Test fun malformedOrStaleHighWithMissingFreePreservesFunctionalFailure() = runBlocking {
        for (failure in listOf(LiteVipSourceFailure.InvalidProviderResponse, LiteVipSourceFailure.StaleSession)) {
            var freeCalls = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository {
                    freeCalls++
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
                },
                vip = { LiteVipSourceResult.Failure(failure) },
            )
            assertEquals(
                RemotePlaybackSourceResult.Failure(failure.toRemoteFailure()),
                repository.resolve(request(AudioQuality.HiRes)),
            )
            assertEquals(1, freeCalls)
        }
    }

    @Test fun malformedOrStaleHighProviderResponseDoesNotBlockIndependentFree() = runBlocking {
        for (failure in listOf(LiteVipSourceFailure.InvalidProviderResponse, LiteVipSourceFailure.StaleSession)) {
            var freeCalls = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository {
                    freeCalls++
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://fsandroid.kugou.com/free.mp3", AudioQuality.Standard),
                    )
                },
                vip = { LiteVipSourceResult.Failure(failure) },
            )
            val result = repository.resolve(request(AudioQuality.HiRes))
            assertTrue(result is RemotePlaybackSourceResult.Success)
            assertEquals(AudioQuality.Standard, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
            assertEquals(1, freeCalls)
        }
    }

    @Test fun highPreferenceShortTimeoutCannotBlockDevicePreparationAndIndependentFreeRetry() = runBlocking {
        var freeCalls = 0
        var prepareCalls = 0
        var shortCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                if (freeCalls == 1) {
                    RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
                } else {
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://fsandroid.kugou.com/free-after-529.mp3", AudioQuality.Standard),
                    )
                }
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession) },
            shortVip = {
                shortCalls++
                LiteVipSourceResult.Failure(LiteVipSourceFailure.Timeout)
            },
            prepareLiteDevice = { prepareCalls++ },
        )

        val result = repository.resolve(request(AudioQuality.HiRes))
        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertEquals(AudioQuality.Standard, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
        assertEquals(2, freeCalls)
        assertEquals(1, shortCalls)
        assertEquals(1, prepareCalls)
    }

    @Test fun freeFallbackFailureDoesNotFabricateSuccessAndWrongBackendCannotDispatch() = runBlocking {
        var freeCalls = 0
        var vipCalls = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                freeCalls++
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = {
                vipCalls++
                LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement)
            },
        )
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.VipRequired),
            repository.resolve(request(AudioQuality.HiRes)),
        )
        assertEquals(1, freeCalls)
        assertEquals(1, vipCalls)
        assertTrue(repository.resolve(request(AudioQuality.HiRes, binding = standard)) is RemotePlaybackSourceResult.Failure)
        assertEquals(1, freeCalls)
        assertEquals(1, vipCalls)
    }

    @Test fun devicePreparationAccountSwitchOrLogoutCannotContinueOldAuthenticatedAttempt() = runBlocking {
        for (replacement in listOf<String?>("B", null)) {
            var generation: String? = "A"
            var freeCalls = 0
            var prepares = 0
            val repository = KugouLiteUnifiedPlaybackSourceRepository(
                freeStandard = RemotePlaybackSourceRepository {
                    freeCalls++
                    if (freeCalls == 1) {
                        RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired)
                    } else {
                        RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
                    }
                },
                vip = { error("Standard request must not enter high resolver") },
                sessionGeneration = { generation },
                authenticatedAttempt = { true },
                prepareLiteDevice = {
                    prepares++
                    generation = replacement
                },
            )

            assertEquals(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
                repository.resolve(request(AudioQuality.Standard)),
            )
            assertEquals(1, prepares)
            assertEquals(2, freeCalls)
        }
    }

    @Test fun highTierExhaustionPreservesOnlyStandardEffectiveFavoriteMetadata() = runBlocking {
        val standardHash = "99999999999999999999999999999999"
        val standardMetadata = RemoteFavoriteWriteMetadata(
            providerHash = standardHash,
            timelenMs = 210_000L,
            sizeBytes = 654321L,
            providerBitrate = 128000,
        )
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            shortVip = {
                LiteVipSourceResult.Success(
                    LiteVipResolvedSource(
                        playable = RemotePlayableSource(
                            uri = "https://fsandroid.kugou.com/standard-effective.mp3",
                            resolvedQuality = AudioQuality.Standard,
                            favoriteWriteMetadata = standardMetadata,
                        ),
                        requestedQuality = AudioQuality.Standard,
                        effectiveQuality = AudioQuality.Standard,
                        effectiveRenditionHash = standardHash,
                        resolvedQuality = AudioQuality.Standard,
                    ),
                )
            },
        )

        val result = repository.resolve(request(AudioQuality.HiRes)) as RemotePlaybackSourceResult.Success

        assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
        assertEquals(standardHash, result.source.favoriteWriteMetadata?.providerHash)
        assertNotEquals(hash, result.source.favoriteWriteMetadata?.providerHash)
    }
}
