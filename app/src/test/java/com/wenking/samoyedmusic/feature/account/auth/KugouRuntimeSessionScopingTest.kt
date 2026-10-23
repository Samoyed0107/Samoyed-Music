package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.playback.PlaybackServiceAuthRuntimes
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.KugouLiteVipSourceResolver
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipSourceResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KugouRuntimeSessionScopingTest {
    @Test
    fun playbackServiceSelectedLiteAuthorityReachesEntitlementWithoutStandardDispatch() = runTest {
        val standardGateway = TestGateway()
        val liteGateway = TestGateway()
        val store = MemoryNamespacedCredentialStore(mapOf(
            KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 1),
            KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 1),
        ))
        val standard = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, standardGateway), this)
        val lite = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, liteGateway), this,
            dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val selected = PlaybackServiceAuthRuntimes(standard, lite)
        val playback = RemotePlaybackSourceRequest(
            identity = RemotePlaybackSourceIdentity.KugouProviderNative("222", "444"),
            fileHash = "0123456789abcdef0123456789abcdef",
            playbackAccess = PlaybackAccess.Unresolved,
            requestedQuality = AudioQuality.HiRes,
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(KugouBackend.LITE),
                KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
            ),
        )
        val result = KugouLiteVipSourceResolver.production(selected.lite) { 0L }
            .resolve(LiteVipSourceRequest(playback))
        assertTrue(result is LiteVipSourceResult.Failure)
        assertEquals(1, liteGateway.executionCount)
        assertEquals(0, standardGateway.executionCount)
        assertTrue(selected.lite.authenticatedRequestContext != null)
    }

    @Test
    fun playbackServiceAssembly_usesIndependentCurrentStandardAndLiteAuthorities() = runTest {
        val standardGateway = TestGateway()
        val liteGateway = TestGateway()
        val store = MemoryNamespacedCredentialStore(mapOf(
            KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 1),
            KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 1),
        ))
        val standard = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, standardGateway), this)
        val lite = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, liteGateway), this,
            dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val assembly = PlaybackServiceAuthRuntimes(standard, lite)
        val standardContext = requireNotNull(assembly.standard.authenticatedRequestContext)
        val liteContext = requireNotNull(assembly.lite.authenticatedRequestContext)
        assertEquals(KugouSessionNamespace.LITE, liteContext.sessionNamespace)
        assertEquals(KugouSessionNamespace.STANDARD, standardContext.sessionNamespace)
        assertFalse(assembly.lite.isCurrent(standardContext))
        assertFalse(assembly.standard.isCurrent(liteContext))
        assertThrows(IllegalArgumentException::class.java) { PlaybackServiceAuthRuntimes(lite, standard) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackServiceAuthRuntimes(standard, standard) }
        assembly.standard.logout()
        assertTrue(assembly.lite.isCurrent(liteContext))
        assertFalse(assembly.standard.isCurrent(standardContext))
        assembly.lite.logout()
        assertFalse(assembly.lite.isCurrent(liteContext))
        assertEquals(0, standardGateway.executionCount)
        assertEquals(0, liteGateway.executionCount)
    }

    @Test
    fun publishedExecutor_requiresSharedRegistryAuthority_beforeEnteringCapturedLowerExecutor() = runTest {
        val gateway = TestGateway()
        val c = controller(KugouSessionNamespace.STANDARD,
            MemoryNamespacedCredentialStore(mapOf(KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 1))), gateway)
        val registry = KugouRuntimeSessionRegistry(
            KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.STANDARD),
            KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE),
        )
        val runtime = ProductionAuthRuntime(c, this, dispatchRegistryFactory = { registry })
        advanceUntilIdle()
        val published = requireNotNull(runtime.authenticatedRequestContext)
        val request = AuthenticatedRequest(KugouBackend.STANDARD, AuthenticatedRequestPurpose("offline"), "/offline")
        assertEquals(200, (c.state as ProductionAuthState.LoggedIn).context.executor.execute(request).statusCode)
        assertEquals(1, gateway.executionCount)
        assertEquals(501, published.executor.execute(request).statusCode)
        assertEquals(1, gateway.executionCount)
        assertTrue(runtime.isCurrent(published))
    }

    @Test
    fun productionComposition_ownsSharedResolver_andPublishesDispatchFacingExecutor() = runTest {
        val c = controller(KugouSessionNamespace.STANDARD,
            MemoryNamespacedCredentialStore(mapOf(KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 1))), TestGateway())
        val runtime = ProductionAuthRuntime(c, this)
        advanceUntilIdle()
        val context = requireNotNull(runtime.authenticatedRequestContext)
        val lower = (c.state as ProductionAuthState.LoggedIn).context
        assertNotSame("Published executor must cross shared 3D seam", lower.executor, context.executor)
        assertSame(runtime.dispatchResolver, runtime.dispatchResolver)
        assertEquals(200, context.executor.execute(AuthenticatedRequest(KugouBackend.STANDARD, AuthenticatedRequestPurpose("offline"), "/offline")).statusCode)
        assertEquals(KugouAuthenticatedDispatchResolution.SessionUnavailable(KugouBackend.LITE, KugouSessionNamespace.LITE),
            runtime.dispatchResolver.resolve(KugouBackend.LITE))
        assertTrue(runtime.isCurrent(context))
    }

    @Test
    fun generationAuthorities_areNamespaceQualifiedAndRejectCrossNamespaceTokens() {
        val standard = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD)
        val lite = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE)

        val standardToken = standard.advance()
        val liteToken = lite.advance()

        assertEquals(KugouSessionNamespace.STANDARD, standardToken.namespace)
        assertEquals(KugouSessionNamespace.LITE, liteToken.namespace)
        assertTrue(standard.isCurrent(standardToken))
        assertTrue(lite.isCurrent(liteToken))
        assertFalse(standard.isCurrent(liteToken))
        assertFalse(lite.isCurrent(standardToken))
    }

    @Test
    fun generationAuthorities_advanceIndependentlyAndConcurrently() {
        val standard = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD)
        val lite = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)

        try {
            val standardWork = pool.submit {
                assertTrue(start.await(3, TimeUnit.SECONDS))
                repeat(500) { standard.advance() }
            }
            val liteWork = pool.submit {
                assertTrue(start.await(3, TimeUnit.SECONDS))
                repeat(300) { lite.advance() }
            }
            start.countDown()
            standardWork.get(3, TimeUnit.SECONDS)
            liteWork.get(3, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }

        assertEquals(500L, standard.current().value)
        assertEquals(300L, lite.current().value)
        assertEquals(KugouSessionNamespace.STANDARD, standard.current().namespace)
        assertEquals(KugouSessionNamespace.LITE, lite.current().namespace)
    }

    @Test
    fun registry_returnsStableDistinctRuntimeScopes() {
        val standard = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.STANDARD)
        val lite = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE)
        val registry = KugouRuntimeSessionRegistry(standard, lite)

        assertSame(standard, registry.scope(KugouSessionNamespace.STANDARD))
        assertSame(standard, registry.scope(KugouSessionNamespace.STANDARD))
        assertSame(lite, registry.scope(KugouSessionNamespace.LITE))
        assertNotSame(standard, lite)
        assertEquals(KugouSessionNamespace.STANDARD, standard.namespace)
        assertEquals(KugouSessionNamespace.LITE, lite.namespace)
        assertNotSame(standard.generationAuthority, lite.generationAuthority)
    }

    @Test
    fun loggedOutLiteRuntimeScope_doesNotImplyProductionLiteAuthentication() {
        val lite = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE)

        assertEquals(ProductionAuthState.LoggedOut, lite.state.value)
        assertNull(lite.authRuntime)
        assertNull(lite.authenticatedRequestContext)
    }

    @Test
    fun defaultProductionControllerCompatibility_isExplicitlyStandardScoped() {
        val controller = controller(
            KugouSessionNamespace.STANDARD,
            MemoryNamespacedCredentialStore(),
            TestGateway(),
        )

        assertEquals(KugouSessionNamespace.STANDARD, controller.sessionNamespace)
        assertEquals(KugouSessionNamespace.STANDARD, controller.sessionGeneration.namespace)
    }

    @Test
    fun sharedNamespacedStore_controllersRestoreOnlyTheirOwnCredentials() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, uid = "same-user", version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())

        standard.restore()
        lite.restore()

        val standardContext = (standard.state as ProductionAuthState.LoggedIn).context
        val liteContext = (lite.state as ProductionAuthState.LoggedIn).context
        assertEquals(KugouSessionNamespace.STANDARD, standardContext.sessionNamespace)
        assertEquals(KugouSessionNamespace.LITE, liteContext.sessionNamespace)
        assertEquals(standardCredential, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun standardLogout_invalidatesOnlyStandardRuntimeAndCredential() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        standard.restore()
        lite.restore()
        val liteGeneration = lite.sessionGeneration
        val liteState = lite.state

        standard.logout()

        assertEquals(ProductionAuthState.LoggedOut, standard.state)
        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(liteGeneration, lite.sessionGeneration)
        assertEquals(liteState, lite.state)
    }

    @Test
    fun syntheticLiteLogout_invalidatesOnlyLiteRuntimeAndCredential() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        standard.restore()
        lite.restore()
        val standardGeneration = standard.sessionGeneration
        val standardState = standard.state

        lite.logout()

        assertEquals(ProductionAuthState.LoggedOut, lite.state)
        assertNull(store.load(KugouSessionNamespace.LITE))
        assertEquals(standardCredential, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(standardGeneration, standard.sessionGeneration)
        assertEquals(standardState, standard.state)
    }

    @Test
    fun standardLogin_writesStandardOnlyAndDoesNotBorrowLiteCredential() = runTest {
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 8)
        val store = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.LITE to liteCredential),
        )
        val standard = controller(
            KugouSessionNamespace.STANDARD,
            store,
            TestGateway(loginCredential = standardCredential),
        )

        val result = standard.loginBySms(
            requireNotNull(MainlandChinaPhone.parse("13800138000")),
            "123456",
        )

        assertTrue(result is AuthGatewayResult.Success)
        assertEquals(standardCredential, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(
            KugouSessionNamespace.STANDARD,
            (standard.state as ProductionAuthState.LoggedIn).context.sessionNamespace,
        )
    }

    @Test
    fun standardProviderInvalidation_doesNotMutateSyntheticLiteScope() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        standard.restore()
        lite.restore()
        val liteGeneration = lite.sessionGeneration
        val liteState = lite.state

        standard.invalidateProviderSession(ProviderSessionInvalidation.Revoked)

        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(liteGeneration, lite.sessionGeneration)
        assertEquals(liteState, lite.state)
        assertTrue(standard.state is ProductionAuthState.ReAuthRequired)
    }

    @Test
    fun standardValidationFailure_doesNotMutateSyntheticLiteScope() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(
            KugouSessionNamespace.STANDARD,
            store,
            TestGateway(validationFailure = AuthFailure.InvalidCredentials),
        )
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        lite.restore()
        val liteGeneration = lite.sessionGeneration
        val liteState = lite.state

        standard.restore()

        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(liteGeneration, lite.sessionGeneration)
        assertEquals(liteState, lite.state)
        assertTrue(standard.state is ProductionAuthState.ReAuthRequired)
    }

    @Test
    fun durableCredentials_areNeverBorrowedAcrossNamespaces() {
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val liteOnly = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.LITE to liteCredential),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, liteOnly, TestGateway())
        assertEquals(ProductionAuthState.LoggedOut, standard.initialRuntimeSnapshot().state)
        assertEquals(liteCredential, liteOnly.load(KugouSessionNamespace.LITE))

        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val standardOnly = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.STANDARD to standardCredential),
        )
        val lite = controller(KugouSessionNamespace.LITE, standardOnly, TestGateway())
        assertEquals(ProductionAuthState.LoggedOut, lite.initialRuntimeSnapshot().state)
        assertEquals(standardCredential, standardOnly.load(KugouSessionNamespace.STANDARD))
    }

    @Test
    fun liteController_rejectsLegacySingleSlotCredentialStore() {
        val legacyStore = object : AccountCredentialStore {
            private var value: AccountCredentialEnvelope? =
                credential(KugouSessionNamespace.STANDARD, version = 1)

            override fun load(): AccountCredentialEnvelope? = value

            override fun replace(envelope: AccountCredentialEnvelope) {
                value = envelope
            }

            override fun clear() {
                value = null
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            controller(KugouSessionNamespace.LITE, legacyStore, TestGateway())
        }
    }

    @Test
    fun sameUidAndSameNumericGeneration_areNotCurrentAcrossNamespaces() = runTest {
        val uid = "same-user"
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, uid, 1),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, uid, 1),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        val liteRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.LITE, store, TestGateway()),
            this,
            dispatchRegistryFactory = ::syntheticLiteRegistry,
        )
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteContext = requireNotNull(liteRuntime.authenticatedRequestContext)

        assertEquals(standardContext.sessionGeneration.value, liteContext.sessionGeneration.value)
        assertFalse(standardRuntime.isCurrent(liteContext))
        assertFalse(liteRuntime.isCurrent(standardContext))
        assertTrue(standardRuntime.isCurrent(standardContext))
        assertTrue(liteRuntime.isCurrent(liteContext))
    }

    @Test
    fun runtimeReconstruction_sameNamespaceSameUidAndNumericGeneration_rejectsPriorContext() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to
                    credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 1),
            ),
        )
        val firstRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        advanceUntilIdle()
        val firstContext = requireNotNull(firstRuntime.authenticatedRequestContext)

        val reconstructedRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        advanceUntilIdle()
        val reconstructedContext = requireNotNull(reconstructedRuntime.authenticatedRequestContext)

        assertEquals(firstContext.accountIdentity, reconstructedContext.accountIdentity)
        assertEquals(firstContext.sessionGeneration.value, reconstructedContext.sessionGeneration.value)
        assertEquals(firstContext.sessionNamespace, reconstructedContext.sessionNamespace)
        assertFalse(reconstructedRuntime.isCurrent(firstContext))
        assertTrue(reconstructedRuntime.isCurrent(reconstructedContext))
    }

    @Test
    fun staleResultFencing_isIndependentAcrossStandardAndSyntheticLite() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 3),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        val liteRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.LITE, store, TestGateway()),
            this,
            dispatchRegistryFactory = ::syntheticLiteRegistry,
        )
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteContext = requireNotNull(liteRuntime.authenticatedRequestContext)
        val standardRequest = AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = AuthenticatedRequestPurpose("3r-test"),
            endpoint = "/offline",
        )
        val liteRequest = AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = AuthenticatedRequestPurpose("3r-test"),
            endpoint = "/offline",
        )

        standardRuntime.logout()

        assertEquals(
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
            standardContext.executor.execute(standardRequest).statusCode,
        )
        assertEquals(200, liteContext.executor.execute(liteRequest).statusCode)
        assertTrue(liteRuntime.isCurrent(liteContext))
    }

    @Test
    fun backendMapping_isExactAndTyped() {
        assertEquals(KugouSessionNamespace.STANDARD, KugouSessionNamespace.fromBackend(KugouBackend.STANDARD))
        assertEquals(KugouSessionNamespace.LITE, KugouSessionNamespace.fromBackend(KugouBackend.LITE))
    }

    @Test
    fun explicitBackend_resolvesOnlyMatchingRuntimeContext() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 1),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, uid = "same-user", version = 1),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        val liteRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, TestGateway()), this, dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                KugouRuntimeSessionScope.fromRuntime(liteRuntime),
            ),
        )

        val standard = resolver.resolve(KugouBackend.STANDARD) as KugouAuthenticatedDispatchResolution.Ready
        val lite = resolver.resolve(KugouBackend.LITE) as KugouAuthenticatedDispatchResolution.Ready

        assertEquals(KugouBackend.STANDARD, standard.binding.backend)
        assertEquals(KugouSessionNamespace.STANDARD, standard.binding.sessionNamespace)
        assertEquals(KugouSessionNamespace.STANDARD, standard.binding.context.sessionNamespace)
        assertEquals(KugouBackend.LITE, lite.binding.backend)
        assertEquals(KugouSessionNamespace.LITE, lite.binding.sessionNamespace)
        assertEquals(KugouSessionNamespace.LITE, lite.binding.context.sessionNamespace)
    }

    @Test
    fun loggedOutLite_isTypedUnavailableAndNeverFallsBackToLoggedInStandard() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7)),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val resolver = KugouAuthenticatedDispatchResolver(KugouRuntimeSessionRegistry.production(standardRuntime))

        assertEquals(
            KugouAuthenticatedDispatchResolution.SessionUnavailable(
                KugouBackend.LITE,
                KugouSessionNamespace.LITE,
            ),
            resolver.resolve(KugouBackend.LITE),
        )
        assertTrue(standardRuntime.isCurrent(standardContext))
        assertTrue(standardRuntime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun namespaceBoundExecutors_rejectCrossBackendRequestsInBothDirections() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 1),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, uid = "same-user", version = 1),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        val liteRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, TestGateway()), this, dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteContext = requireNotNull(liteRuntime.authenticatedRequestContext)
        val standardRequest = AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = AuthenticatedRequestPurpose("3d-standard"),
            endpoint = "/offline",
        )
        val liteRequest = AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = AuthenticatedRequestPurpose("3d-lite"),
            endpoint = "/offline",
        )

        assertEquals(200, standardContext.executor.execute(standardRequest).statusCode)
        assertEquals(200, liteContext.executor.execute(liteRequest).statusCode)
        assertEquals(
            AUTHENTICATED_RESPONSE_AUTHORITY_MISMATCH_STATUS,
            standardContext.executor.execute(liteRequest).statusCode,
        )
        assertEquals(
            AUTHENTICATED_RESPONSE_AUTHORITY_MISMATCH_STATUS,
            liteContext.executor.execute(standardRequest).statusCode,
        )
    }

    @Test
    fun sameUidAndSameNumericGeneration_cannotCrossBackendDispatch() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 1),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, uid = "same-user", version = 1),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        val liteRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, TestGateway()), this, dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteContext = requireNotNull(liteRuntime.authenticatedRequestContext)
        assertEquals(standardContext.accountIdentity, liteContext.accountIdentity)
        assertEquals(standardContext.sessionGeneration.value, liteContext.sessionGeneration.value)
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                KugouRuntimeSessionScope.fromRuntime(liteRuntime),
            ),
        )

        assertTrue(
            resolver.resolve(KugouBackend.LITE, standardContext) is
                KugouAuthenticatedDispatchResolution.NamespaceMismatch,
        )
        assertTrue(
            resolver.resolve(KugouBackend.STANDARD, liteContext) is
                KugouAuthenticatedDispatchResolution.NamespaceMismatch,
        )
    }

    @Test
    fun reconstructedOldContext_isRejectedThroughDispatchResolution() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 1)),
        )
        val firstRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        advanceUntilIdle()
        val oldContext = requireNotNull(firstRuntime.authenticatedRequestContext)
        val reconstructedRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        advanceUntilIdle()
        val currentContext = requireNotNull(reconstructedRuntime.authenticatedRequestContext)
        assertEquals(oldContext.sessionGeneration.value, currentContext.sessionGeneration.value)
        assertTrue(oldContext.sessionGeneration.runtimeIncarnation != currentContext.sessionGeneration.runtimeIncarnation)
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(reconstructedRuntime),
                KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE),
            ),
        )

        assertTrue(
            resolver.resolve(KugouBackend.STANDARD, oldContext) is
                KugouAuthenticatedDispatchResolution.StaleContext,
        )
        assertTrue(
            resolver.resolve(KugouBackend.STANDARD, currentContext) is
                KugouAuthenticatedDispatchResolution.Ready,
        )
    }

    @Test
    fun bindingRejectsRequestBackendMismatch_withoutRetaggingContext() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7)),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        advanceUntilIdle()
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE),
            ),
        )
        val binding = (resolver.resolve(KugouBackend.STANDARD) as KugouAuthenticatedDispatchResolution.Ready).binding

        val response = binding.execute(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = AuthenticatedRequestPurpose("3d-backend-mismatch"),
                endpoint = "/offline",
            ),
        )

        assertEquals(AUTHENTICATED_RESPONSE_AUTHORITY_MISMATCH_STATUS, response.statusCode)
        assertEquals(KugouBackend.STANDARD, binding.backend)
        assertEquals(KugouSessionNamespace.STANDARD, binding.context.sessionNamespace)
    }

    @Test
    fun providerInvalidation_staysBoundToOriginatingNamespace() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 3),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        val liteRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, TestGateway()), this, dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                KugouRuntimeSessionScope.fromRuntime(liteRuntime),
            ),
        )
        val liteBinding = (resolver.resolve(KugouBackend.LITE) as KugouAuthenticatedDispatchResolution.Ready).binding

        assertEquals(
            ProviderSessionInvalidationResult.Invalidated,
            liteBinding.invalidateProviderSession(ProviderSessionInvalidation.Revoked),
        )
        assertTrue(liteRuntime.state.value is ProductionAuthState.ReAuthRequired)
        assertTrue(standardRuntime.isCurrent(standardContext))
        assertTrue(standardRuntime.state.value is ProductionAuthState.LoggedIn)
        assertEquals(
            credential(KugouSessionNamespace.STANDARD, version = 7),
            store.load(KugouSessionNamespace.STANDARD),
        )
        assertNull(store.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun capturedStandardBinding_isNotRetaggedByOtherNamespaceStateChange() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 3),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        val liteRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, TestGateway()), this, dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                KugouRuntimeSessionScope.fromRuntime(liteRuntime),
            ),
        )
        val binding = (resolver.resolve(KugouBackend.STANDARD) as KugouAuthenticatedDispatchResolution.Ready).binding
        val generation = binding.context.sessionGeneration

        liteRuntime.logout()

        val response = binding.execute(
            AuthenticatedRequest(
                backend = KugouBackend.STANDARD,
                purpose = AuthenticatedRequestPurpose("3d-in-flight-standard"),
                endpoint = "/offline",
            ),
        )
        assertEquals(200, response.statusCode)
        assertEquals(KugouBackend.STANDARD, binding.backend)
        assertEquals(KugouSessionNamespace.STANDARD, binding.sessionNamespace)
        assertEquals(generation, binding.context.sessionGeneration)
    }

    @Test
    fun concurrentExplicitDispatchResolution_hasNoSharedCurrentBackendSelector() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 3),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.STANDARD, store, TestGateway()), this)
        val liteRuntime = ProductionAuthRuntime(controller(KugouSessionNamespace.LITE, store, TestGateway()), this, dispatchRegistryFactory = ::syntheticLiteRegistry)
        advanceUntilIdle()
        val resolver = KugouAuthenticatedDispatchResolver(
            KugouRuntimeSessionRegistry(
                KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                KugouRuntimeSessionScope.fromRuntime(liteRuntime),
            ),
        )
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val standard = pool.submit<KugouAuthenticatedDispatchBinding> {
                start.await()
                (resolver.resolve(KugouBackend.STANDARD) as KugouAuthenticatedDispatchResolution.Ready).binding
            }
            val lite = pool.submit<KugouAuthenticatedDispatchBinding> {
                start.await()
                (resolver.resolve(KugouBackend.LITE) as KugouAuthenticatedDispatchResolution.Ready).binding
            }
            start.countDown()

            val standardBinding = standard.get(3, TimeUnit.SECONDS)
            val liteBinding = lite.get(3, TimeUnit.SECONDS)
            assertEquals(KugouBackend.STANDARD, standardBinding.backend)
            assertEquals(KugouBackend.LITE, liteBinding.backend)
            assertEquals(KugouSessionNamespace.STANDARD, standardBinding.context.sessionNamespace)
            assertEquals(KugouSessionNamespace.LITE, liteBinding.context.sessionNamespace)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun syntheticLiteRegistry(runtime: ProductionAuthRuntime) = KugouRuntimeSessionRegistry(
        KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.STANDARD),
        KugouRuntimeSessionScope.fromRuntime(runtime),
    )

    private fun controller(
        namespace: KugouSessionNamespace,
        store: AccountCredentialStore,
        gateway: TestGateway,
    ): ProductionAuthController = ProductionAuthController(
        installIdentityOwner = InstallDeviceIdentityOwner(
            TestInstallStore(testDevice()),
            InstallDeviceIdentityFactory(
                randomId = sequenceOf("install", "seed", "uuid").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid" },
            ),
        ),
        credentialStore = store,
        gateway = gateway,
        secureSessionValidator = gateway,
        generationAuthority = SessionGenerationAuthority(namespace = namespace),
    )

    private fun credential(
        namespace: KugouSessionNamespace,
        uid: String = "user-42",
        version: Long,
    ): AccountCredentialEnvelope = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, uid),
        token = "fixture-${namespace.storageToken}-$version",
        protocolProfile = if (namespace == KugouSessionNamespace.STANDARD) {
            "kugou-standard-android"
        } else {
            "synthetic-lite-test-profile"
        },
        credentialVersion = version,
    )

    private fun testDevice(): InstallDeviceIdentity = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "mid",
        uuid = "uuid",
        deviceCode = "android-test",
        dfid = "dfid-test",
    )

    private class MemoryNamespacedCredentialStore(
        initial: Map<KugouSessionNamespace, AccountCredentialEnvelope> = emptyMap(),
    ) : NamespacedAccountCredentialStore {
        private val values = initial.toMutableMap()

        @Synchronized
        override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? = values[namespace]

        @Synchronized
        override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) {
            values[namespace] = envelope
        }

        @Synchronized
        override fun clear(namespace: KugouSessionNamespace) {
            values.remove(namespace)
        }

        @Synchronized
        override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = values.toMap()
    }

    private class TestInstallStore(initial: InstallDeviceIdentity) : InstallDeviceIdentityStore {
        private var value: InstallDeviceIdentity? = initial
        override fun load(): InstallDeviceIdentity? = value
        override fun replace(identity: InstallDeviceIdentity) { value = identity }
    }

    private class TestGateway(
        private val loginCredential: AccountCredentialEnvelope? = null,
        private val validationFailure: AuthFailure? = null,
    ) : AuthProviderGateway, SecureSessionValidator {
        override val isConfiguredByEvidence: Boolean = true
        var executionCount: Int = 0
            private set

        override suspend fun validate(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            validationFailure?.let { AuthGatewayResult.Failure(it) }
                ?: AuthGatewayResult.Success(credential)

        override suspend fun registerDevice(
            device: InstallDeviceIdentity,
            credential: AccountCredentialEnvelope?,
        ): AuthGatewayResult<DeviceRegistrationResult> =
            AuthGatewayResult.Success(DeviceRegistrationResult(requireNotNull(device.dfid)))

        override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
            error("Unused in runtime session scoping tests.")

        override suspend fun pollQrChallenge(
            challenge: QrLoginChallenge,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<QrPollResult> = error("Unused in runtime session scoping tests.")

        override suspend fun sendSmsCode(
            phone: MainlandChinaPhone,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<SmsSendReceipt> = AuthGatewayResult.Success(SmsSendReceipt())

        override suspend fun loginBySms(
            phone: MainlandChinaPhone,
            verificationCode: String,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            AuthGatewayResult.Success(requireNotNull(loginCredential))

        override fun authenticatedExecutor(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
            executionCount++
            AuthenticatedResponse(200, "synthetic-3r-ok")
        }
    }
}
