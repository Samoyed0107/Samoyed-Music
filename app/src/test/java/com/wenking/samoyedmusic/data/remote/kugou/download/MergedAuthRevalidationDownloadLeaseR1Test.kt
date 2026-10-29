package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthProviderGateway
import com.wenking.samoyedmusic.feature.account.auth.AuthRevalidationPolicy
import com.wenking.samoyedmusic.feature.account.auth.AuthRevalidationTrigger
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.DeviceRegistrationResult
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentityFactory
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentityOwner
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentityStore
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.KugouRuntimeSessionRegistry
import com.wenking.samoyedmusic.feature.account.auth.KugouRuntimeSessionScope
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.NamespacedAccountCredentialStore
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthController
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.feature.account.auth.SecureSessionValidator
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt
import com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectResult
import com.wenking.samoyedmusic.feature.download.DownloadSourceDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadTransferPhase
import com.wenking.samoyedmusic.feature.download.DownloadTransferResult
import com.wenking.samoyedmusic.feature.download.DownloadTransferState
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAdmission
import com.wenking.samoyedmusic.feature.download.ManagedDownloadCoordinator
import com.wenking.samoyedmusic.feature.download.ManagedDownloadMediaStoreGateway
import com.wenking.samoyedmusic.feature.download.ManagedDownloadOperationResult
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPublicationRequest
import com.wenking.samoyedmusic.feature.download.MediaStoreAssetInspection
import com.wenking.samoyedmusic.feature.download.MediaStoreDeleteResult
import com.wenking.samoyedmusic.feature.download.MediaStorePublicationTicket
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-contract regression for the actual merged E revalidation authority and CD Download lease.
 * Leases are obtained through KugouLiteDownloadAuthority(runtime), not a pure-function substitute.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MergedAuthRevalidationDownloadLeaseR1Test {
    @Test
    fun I1_successfulRevalidationPublishesNewGenerationAndOldDownloadLeaseIsStale() = runTest {
        val fixture = loggedInFixture(
            AuthGatewayResult.Success(CREDENTIAL_A),
            AuthGatewayResult.Failure(AuthFailure.Network),
            AuthGatewayResult.Success(CREDENTIAL_A),
        )
        val oldLease = requireNotNull(fixture.acceptStandardDownload().descriptor.transferSessionLease)
        val generationA = fixture.runtime.authenticatedRequestContext!!.sessionGeneration

        fixture.runtime.startRestore()
        advanceUntilIdle()
        assertTrue(fixture.runtime.state.value is ProductionAuthState.ValidationUnavailable)
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(REVALIDATION_DELAY_MS)
        advanceUntilIdle()

        val current = fixture.runtime.authenticatedRequestContext
        assertNotNull(current)
        assertTrue(current!!.sessionGeneration.value > generationA.value)
        var ran = false
        assertSame(
            DownloadSessionSideEffectResult.Stale,
            oldLease.runIfCurrent {
                ran = true
                Unit
            },
        )
        assertFalse(ran)
    }

    @Test
    fun I2_logoutRejectsOldDownloadLeaseFinalSideEffect() = runTest {
        val fixture = loggedInFixture(AuthGatewayResult.Success(CREDENTIAL_A))
        val oldLease = requireNotNull(fixture.acceptStandardDownload().descriptor.transferSessionLease)

        fixture.runtime.logout()

        var ran = false
        assertSame(
            DownloadSessionSideEffectResult.Stale,
            oldLease.runIfCurrent {
                ran = true
                Unit
            },
        )
        assertFalse(ran)
        assertSame(ProductionAuthState.LoggedOut, fixture.runtime.state.value)
    }

    @Test
    fun I3_accountSwitchCannotPublishOldAccountDownloadIntoNewAccount() = runTest {
        val fixture = loggedInFixture(AuthGatewayResult.Success(CREDENTIAL_A))
        val oldLease = requireNotNull(fixture.acceptStandardDownload().descriptor.transferSessionLease)
        fixture.gateway.nextSmsCredential = CREDENTIAL_B

        val login = fixture.runtime.loginOperations.loginBySms(
            requireNotNull(MainlandChinaPhone.parse("13800138000")),
            "123456",
        )

        assertTrue(login is AuthGatewayResult.Success)
        assertEquals(ACCOUNT_B, fixture.runtime.authenticatedRequestContext?.accountIdentity)
        var ran = false
        assertSame(
            DownloadSessionSideEffectResult.Stale,
            oldLease.runIfCurrent {
                ran = true
                Unit
            },
        )
        assertFalse(ran)
    }

    @Test
    fun I4_shortLeaseAndLogoutHaveOneLinearizationOrderWithoutDeadlock() = runTest {
        val fixture = loggedInFixture(AuthGatewayResult.Success(CREDENTIAL_A))
        val lease = requireNotNull(fixture.acceptStandardDownload().descriptor.transferSessionLease)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val logoutStarted = CountDownLatch(1)
        val logoutDone = CountDownLatch(1)
        val effectResult = AtomicReference<DownloadSessionSideEffectResult<Unit>>()

        val effectThread = thread(name = "merged-auth-lease-effect") {
            effectResult.set(
                lease.runIfCurrent {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                },
            )
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        val logoutThread = thread(name = "merged-auth-lease-logout") {
            logoutStarted.countDown()
            fixture.runtime.logout()
            logoutDone.countDown()
        }
        assertTrue(logoutStarted.await(5, TimeUnit.SECONDS))
        assertFalse(
            "Logout crossed the in-flight short session side effect.",
            logoutDone.await(100, TimeUnit.MILLISECONDS),
        )

        release.countDown()
        effectThread.join(5_000)
        logoutThread.join(5_000)
        assertFalse(effectThread.isAlive)
        assertFalse(logoutThread.isAlive)
        assertTrue(effectResult.get() is DownloadSessionSideEffectResult.Current)
        assertSame(ProductionAuthState.LoggedOut, fixture.runtime.state.value)
    }

    @Test
    fun I5_longMediaStoreCopyIsOutsideAuthLeaseAndPostCopyPublicationFailsClosed() = runTest {
        val fixture = loggedInFixture(AuthGatewayResult.Success(CREDENTIAL_A))
        val descriptor = fixture.acceptStandardDownload().descriptor
        val copyEntered = CountDownLatch(1)
        val releaseCopy = CountDownLatch(1)
        val finalizeCount = AtomicInteger()
        val repository = AtomicFileManagedDownloadRepository(InMemoryStateFile())
        val coordinator = ManagedDownloadCoordinator(
            repository,
            BlockingCopyMediaStoreGateway(copyEntered, releaseCopy, finalizeCount),
        )
        val partial = File.createTempFile("merged-auth-lease-copy", ".partial").apply {
            writeBytes(ByteArray(FILE_SIZE.toInt()) { it.toByte() })
        }
        try {
            val admitted = coordinator.admitTransfer(
                request = descriptor.requestIdentity,
                presentation = PRESENTATION,
                privatePartial = partial,
                now = 1L,
            ) as ManagedDownloadAdmission.Admitted
            val publication = AtomicReference<ManagedDownloadOperationResult>()
            val publicationThread = thread(name = "merged-auth-long-copy") {
                publication.set(
                    runBlocking {
                        coordinator.publishTransferredBytes(
                            managedDownloadId = admitted.attempt.managedDownloadId,
                            transferResult = bytesComplete(descriptor),
                            privatePartial = partial,
                            now = 2L,
                            sessionCurrent = descriptor.transferSessionCurrent,
                            sessionLease = descriptor.transferSessionLease,
                        )
                    },
                )
            }
            assertTrue(copyEntered.await(5, TimeUnit.SECONDS))

            val logoutStarted = CountDownLatch(1)
            val logoutDone = CountDownLatch(1)
            val logoutThread = thread(name = "merged-auth-long-copy-logout") {
                logoutStarted.countDown()
                fixture.runtime.logout()
                logoutDone.countDown()
            }
            assertTrue(logoutStarted.await(5, TimeUnit.SECONDS))
            assertTrue(
                "Logout was blocked by the full MediaStore copy.",
                logoutDone.await(1, TimeUnit.SECONDS),
            )
            assertTrue(publicationThread.isAlive)

            releaseCopy.countDown()
            publicationThread.join(5_000)
            logoutThread.join(5_000)
            assertFalse(publicationThread.isAlive)
            assertFalse(logoutThread.isAlive)
            assertTrue(publication.get() is ManagedDownloadOperationResult.Failed)
            assertEquals(0, finalizeCount.get())
        } finally {
            releaseCopy.countDown()
            partial.delete()
        }
    }

    @Test
    fun I6_networkRegainRevalidatesBeforeDownloadAuthorityBecomesAvailable() = runTest {
        val fixture = offlineFixture(
            AuthGatewayResult.Failure(AuthFailure.Network),
            AuthGatewayResult.Success(CREDENTIAL_A),
        )
        advanceUntilIdle()
        assertTrue(fixture.runtime.state.value is ProductionAuthState.ValidationUnavailable)
        val callsBefore = fixture.gateway.authenticatedCalls.get()
        assertTrue(fixture.authority.prepareSong(SONG, AudioQuality.Standard) is LiteDownloadAdmission.Rejected)
        assertEquals(callsBefore, fixture.gateway.authenticatedCalls.get())

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(REVALIDATION_DELAY_MS)
        advanceUntilIdle()

        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
        val accepted = fixture.acceptStandardDownload()
        assertTrue(requireNotNull(accepted.descriptor.transferSessionLease).isCurrent())
    }

    @Test
    fun I7_revalidationFailuresRemainDistinctAndNeverBecomeDownloadAuthority() = runTest {
        val cases = listOf(
            FailureCase(
                AuthFailure.Network,
                expectedState = { it is ProductionAuthState.ValidationUnavailable },
                credentialRetained = true,
            ),
            FailureCase(
                AuthFailure.SessionExpired,
                expectedState = { it is ProductionAuthState.ReAuthRequired },
                credentialRetained = false,
            ),
            FailureCase(
                AuthFailure.RiskVerificationRequired("risk-event"),
                expectedState = { it is ProductionAuthState.RiskVerificationRequired },
                credentialRetained = true,
            ),
        )
        for (failureCase in cases) {
            val fixture = offlineFixture(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Failure(failureCase.failure),
            )
            advanceUntilIdle()
            assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
            advanceTimeBy(REVALIDATION_DELAY_MS)
            advanceUntilIdle()

            assertTrue(
                "${failureCase.failure}: ${fixture.runtime.state.value}",
                failureCase.expectedState(fixture.runtime.state.value),
            )
            if (failureCase.credentialRetained) {
                assertEquals(CREDENTIAL_A, fixture.store.load(KugouSessionNamespace.LITE))
            } else {
                assertNull(fixture.store.load(KugouSessionNamespace.LITE))
            }
            val callsBefore = fixture.gateway.authenticatedCalls.get()
            assertTrue(fixture.authority.prepareSong(SONG, AudioQuality.Standard) is LiteDownloadAdmission.Rejected)
            assertEquals(callsBefore, fixture.gateway.authenticatedCalls.get())
        }
    }

    private suspend fun TestScope.loggedInFixture(
        vararg validationResults: AuthGatewayResult<AccountCredentialEnvelope>,
    ): Fixture {
        val store = MemoryCredentialStore().apply {
            replace(KugouSessionNamespace.LITE, CREDENTIAL_A)
        }
        val validator = QueueValidator(*validationResults)
        val gateway = IntegrationGateway()
        val controller = controller(store, validator, gateway)
        controller.restore()
        check(controller.state is ProductionAuthState.LoggedIn) {
            "Fixture initial restore must be logged in, was ${controller.state}"
        }
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
            restoreOnConstruction = false,
            dispatchRegistryFactory = ::syntheticLiteRegistry,
            revalidationPolicy = TEST_REVALIDATION_POLICY,
            monotonicTimeMillis = { testScheduler.currentTime },
        )
        return Fixture(runtime, store, gateway, KugouLiteDownloadAuthority(runtime))
    }

    private fun TestScope.offlineFixture(
        vararg validationResults: AuthGatewayResult<AccountCredentialEnvelope>,
    ): Fixture {
        val store = MemoryCredentialStore().apply {
            replace(KugouSessionNamespace.LITE, CREDENTIAL_A)
        }
        val validator = QueueValidator(*validationResults)
        val gateway = IntegrationGateway()
        val controller = controller(store, validator, gateway)
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
            restoreOnConstruction = true,
            dispatchRegistryFactory = ::syntheticLiteRegistry,
            revalidationPolicy = TEST_REVALIDATION_POLICY,
            monotonicTimeMillis = { testScheduler.currentTime },
        )
        return Fixture(runtime, store, gateway, KugouLiteDownloadAuthority(runtime))
    }

    private fun syntheticLiteRegistry(runtime: ProductionAuthRuntime) = KugouRuntimeSessionRegistry(
        KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.STANDARD),
        KugouRuntimeSessionScope.fromRuntime(runtime),
    )

    private fun controller(
        store: MemoryCredentialStore,
        validator: QueueValidator,
        gateway: IntegrationGateway,
    ) = ProductionAuthController(
        installIdentityOwner = InstallDeviceIdentityOwner(
            MemoryInstallStore(DEVICE),
            InstallDeviceIdentityFactory(),
        ),
        credentialStore = store,
        gateway = gateway,
        secureSessionValidator = validator,
        generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE),
    )

    private data class Fixture(
        val runtime: ProductionAuthRuntime,
        val store: MemoryCredentialStore,
        val gateway: IntegrationGateway,
        val authority: KugouLiteDownloadAuthority,
    ) {
        suspend fun acceptStandardDownload(): LiteDownloadAdmission.Accepted {
            val result = authority.prepareSong(SONG, AudioQuality.Standard)
            check(result is LiteDownloadAdmission.Accepted) { "Expected accepted Download, got $result" }
            check(result.descriptor.transferSessionCurrent != null)
            check(result.descriptor.transferSessionLease != null)
            return result
        }
    }

    private class QueueValidator(
        vararg results: AuthGatewayResult<AccountCredentialEnvelope>,
    ) : SecureSessionValidator {
        private val queue = ArrayDeque(results.toList())
        override val isConfiguredByEvidence: Boolean = true
        private var calls: Int = 0

        override suspend fun validate(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> {
            calls += 1
            check(credential.accountIdentity == ACCOUNT_A)
            return checkNotNull(queue.removeFirstOrNull()) { "No queued validation result for call $calls" }
        }
    }

    private class IntegrationGateway : AuthProviderGateway {
        @Volatile
        var nextSmsCredential: AccountCredentialEnvelope = CREDENTIAL_B
        val authenticatedCalls = AtomicInteger()

        override suspend fun registerDevice(
            device: InstallDeviceIdentity,
            credential: AccountCredentialEnvelope?,
        ): AuthGatewayResult<DeviceRegistrationResult> =
            error("Pre-registered integration test device must not register again.")

        override suspend fun createQrChallenge(
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<QrLoginChallenge> = error("Unexpected QR operation.")

        override suspend fun pollQrChallenge(
            challenge: QrLoginChallenge,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<QrPollResult> = error("Unexpected QR operation.")

        override suspend fun sendSmsCode(
            phone: MainlandChinaPhone,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<SmsSendReceipt> = error("Unexpected SMS send.")

        override suspend fun loginBySms(
            phone: MainlandChinaPhone,
            verificationCode: String,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(nextSmsCredential)

        override fun authenticatedExecutor(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { request ->
            authenticatedCalls.incrementAndGet()
            when (request.purpose) {
                LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> {
                    val root = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
                    val hash = root.getAsJsonArray("resource")[0].asJsonObject["hash"].asString
                    check(hash.equals(HASH, ignoreCase = true))
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$HASH","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}""",
                    )
                }
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},"audio_info":{"hash":"$HASH"}}]}""",
                )
                LITE_DOWNLOAD_SOURCE_PURPOSE -> {
                    val hash = requireNotNull(request.query["hash"])
                    check(hash.equals(HASH, ignoreCase = true))
                    check(request.query["quality"] == "128")
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/integration.mp3"],"hash":"$HASH","std_hash":"$HASH","extName":"mp3","q":"128","timeLength":180,"bitRate":128000,"fileSize":$FILE_SIZE}""",
                    )
                }
                else -> error("Unexpected authenticated purpose ${request.purpose}")
            }
        }
    }

    private class MemoryCredentialStore : NamespacedAccountCredentialStore {
        private val values = ConcurrentHashMap<KugouSessionNamespace, AccountCredentialEnvelope>()
        override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? = values[namespace]
        override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) {
            values[namespace] = envelope
        }
        override fun clear(namespace: KugouSessionNamespace) {
            values.remove(namespace)
        }
        override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = values.toMap()
    }

    private class MemoryInstallStore(initial: InstallDeviceIdentity) : InstallDeviceIdentityStore {
        private val value = AtomicReference<InstallDeviceIdentity?>(initial)
        override fun load(): InstallDeviceIdentity? = value.get()
        override fun replace(identity: InstallDeviceIdentity) {
            value.set(identity)
        }
    }

    private class InMemoryStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            this.payload = payload
        }
    }

    private class BlockingCopyMediaStoreGateway(
        private val copyEntered: CountDownLatch,
        private val releaseCopy: CountDownLatch,
        private val finalizeCount: AtomicInteger,
    ) : ManagedDownloadMediaStoreGateway {
        private val inspections = ConcurrentHashMap<MediaStoreAssetKey, MediaStoreAssetInspection>()

        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket {
            inspections[MEDIA_KEY] = MediaStoreAssetInspection.Present(0L, true)
            return MediaStorePublicationTicket(MEDIA_KEY)
        }

        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long {
            copyEntered.countDown()
            check(releaseCopy.await(5, TimeUnit.SECONDS))
            val count = privatePartial.length()
            inspections[ticket.assetKey] = MediaStoreAssetInspection.Present(count, true)
            return count
        }

        override fun finalize(ticket: MediaStorePublicationTicket): Int {
            finalizeCount.incrementAndGet()
            val current = inspections[ticket.assetKey] as? MediaStoreAssetInspection.Present
            inspections[ticket.assetKey] = MediaStoreAssetInspection.Present(current?.sizeBytes, false)
            return 1
        }

        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            inspections[assetKey] ?: MediaStoreAssetInspection.Missing

        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult {
            inspections.remove(assetKey)
            return MediaStoreDeleteResult.Deleted
        }

        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int = 0
    }

    private data class FailureCase(
        val failure: AuthFailure,
        val expectedState: (ProductionAuthState) -> Boolean,
        val credentialRetained: Boolean,
    )

    private fun bytesComplete(descriptor: DownloadSourceDescriptor): DownloadTransferResult.BytesComplete {
        val partial = DownloadPartialDescriptor.from(descriptor, FILE_SIZE)
        return DownloadTransferResult.BytesComplete(
            DownloadTransferState(
                requestIdentity = descriptor.requestIdentity,
                phase = DownloadTransferPhase.BytesComplete,
                bytesTransferred = FILE_SIZE,
                expectedBytes = FILE_SIZE,
                partial = partial,
            ),
        )
    }

    private companion object {
        const val REVALIDATION_DELAY_MS = 1_000L
        const val FILE_SIZE = 8L
        const val HASH = "0123456789abcdef0123456789abcdef"
        val ACCOUNT_A = AccountIdentity(AccountProvider.KUGOU, "42")
        val ACCOUNT_B = AccountIdentity(AccountProvider.KUGOU, "84")
        val CREDENTIAL_A = AccountCredentialEnvelope(ACCOUNT_A, "session-a", credentialVersion = 1)
        val CREDENTIAL_B = AccountCredentialEnvelope(ACCOUNT_B, "session-b", credentialVersion = 2)
        val DEVICE = InstallDeviceIdentity(
            installationId = "integration-install",
            providerSeed = "integration-seed",
            mid = "123456",
            uuid = "integration-uuid",
            deviceCode = "lite",
            dfid = "registered-lite-dfid",
        )
        val REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")
        val SONG = Song(
            id = REF.canonicalId(),
            hash = HASH,
            title = "integration lease",
            artist = "fixture",
            album = "fixture",
            artworkUrl = null,
            durationMs = 180_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
            providerAlbumId = "444",
        )
        val PRESENTATION = ManagedDownloadPresentationMetadata(
            title = SONG.title,
            artist = SONG.artist,
            album = SONG.album,
            artworkUrl = null,
            durationMs = SONG.durationMs,
        )
        val MEDIA_KEY = MediaStoreAssetKey("external_primary", 9101L)
        val TEST_REVALIDATION_POLICY = AuthRevalidationPolicy(
            baseDelayMillis = REVALIDATION_DELAY_MS,
            maxDelayMillis = REVALIDATION_DELAY_MS,
            rateLimitedDelayMillis = REVALIDATION_DELAY_MS,
        )
    }
}
