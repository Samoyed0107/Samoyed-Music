package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.search.KugouRepositoryRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouCapabilityRouterTest {
    @Test
    fun searchSongsRequestedStandard_routesStandard_withExactProfileAndIndependentAxes() {
        val registry = TestCapabilityRegistry(
            specs = mapOf(
                KugouCapability.SEARCH_SONGS to KugouCapabilityRouteSpec(
                    capability = KugouCapability.SEARCH_SONGS,
                    routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
                ),
            ),
            descriptors = mapOf(
                key(KugouCapability.SEARCH_SONGS, KugouBackend.STANDARD) to standardSearchDescriptor(),
            ),
        )

        val outcome = KugouCapabilityRouter(registry).route(
            capability = KugouCapability.SEARCH_SONGS,
            requestedBackend = KugouBackend.STANDARD,
        )

        val ready = outcome as KugouRouteOutcome.Ready
        assertEquals(KugouCapability.SEARCH_SONGS, ready.binding.capability)
        assertEquals(KugouBackend.STANDARD, ready.binding.requestedBackend)
        assertEquals(KugouBackend.STANDARD, ready.binding.actualBackend)
        assertEquals(KugouRequestProfiles.STANDARD_MAIN_1005_20489.id, ready.binding.profileId)
        assertEquals(KugouRoutingPolicy.PreferenceBasedNewOperation, ready.binding.routingPolicy)

        val descriptor = registry.descriptor(KugouCapability.SEARCH_SONGS, KugouBackend.STANDARD)!!
        assertEquals(KugouProviderEvidenceEligibility.ACCEPTED, descriptor.providerEvidence)
        assertEquals(KugouImplementationStatus.IMPLEMENTED, descriptor.implementationStatus)
        assertEquals(KugouAuthenticationRequirement.ANONYMOUS, descriptor.authenticationRequirement)
        assertEquals(KugouRuntimeAvailability.AVAILABLE, descriptor.runtimeAvailability)
    }

    @Test
    fun fixedStandard_requestedLite_isDeclaredRoutingNotFallback() {
        val descriptor = KugouCapabilityDescriptor(
            capability = KugouCapability.READ_ACCOUNT_MEMBERSHIP,
            backend = KugouBackend.STANDARD,
            providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
            implementationStatus = KugouImplementationStatus.IMPLEMENTED,
            authenticationRequirement = KugouAuthenticationRequirement.AUTHENTICATED,
            runtimeAvailability = KugouRuntimeAvailability.AVAILABLE,
            profileId = KugouRequestProfiles.STANDARD_ACCOUNT_MEMBERSHIP_1005_20829.id,
        )
        val registry = TestCapabilityRegistry(
            specs = mapOf(
                KugouCapability.READ_ACCOUNT_MEMBERSHIP to KugouCapabilityRouteSpec(
                    capability = KugouCapability.READ_ACCOUNT_MEMBERSHIP,
                    routingPolicy = KugouRoutingPolicy.FixedBackend(KugouBackend.STANDARD),
                ),
            ),
            descriptors = mapOf(
                key(KugouCapability.READ_ACCOUNT_MEMBERSHIP, KugouBackend.STANDARD) to descriptor,
            ),
        )

        val outcome = KugouCapabilityRouter(registry).route(
            capability = KugouCapability.READ_ACCOUNT_MEMBERSHIP,
            requestedBackend = KugouBackend.LITE,
        )

        val ready = outcome as KugouRouteOutcome.Ready
        assertEquals(KugouBackend.LITE, ready.binding.requestedBackend)
        assertEquals(KugouBackend.STANDARD, ready.binding.actualBackend)
        assertEquals(KugouRoutingPolicy.FixedBackend(KugouBackend.STANDARD), ready.binding.routingPolicy)
        assertEquals(KugouRequestProfiles.STANDARD_ACCOUNT_MEMBERSHIP_1005_20829.id, ready.binding.profileId)
    }

    @Test
    fun preferenceBasedLiteUnavailable_doesNotSilentlySelectStandard() {
        val liteDescriptor = KugouCapabilityDescriptor(
            capability = KugouCapability.SEARCH_SONGS,
            backend = KugouBackend.LITE,
            providerEvidence = KugouProviderEvidenceEligibility.UNAVAILABLE,
            implementationStatus = KugouImplementationStatus.NOT_IMPLEMENTED,
            authenticationRequirement = KugouAuthenticationRequirement.UNRESOLVED,
            runtimeAvailability = KugouRuntimeAvailability.UNAVAILABLE,
            profileId = null,
        )
        val registry = TestCapabilityRegistry(
            specs = mapOf(
                KugouCapability.SEARCH_SONGS to KugouCapabilityRouteSpec(
                    capability = KugouCapability.SEARCH_SONGS,
                    routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
                ),
            ),
            descriptors = mapOf(
                key(KugouCapability.SEARCH_SONGS, KugouBackend.STANDARD) to standardSearchDescriptor(),
                key(KugouCapability.SEARCH_SONGS, KugouBackend.LITE) to liteDescriptor,
            ),
        )

        val outcome = KugouCapabilityRouter(registry).route(
            capability = KugouCapability.SEARCH_SONGS,
            requestedBackend = KugouBackend.LITE,
        )

        val unavailable = outcome as KugouRouteOutcome.Unavailable
        assertEquals(KugouBackend.LITE, unavailable.requestedBackend)
        assertEquals(KugouBackend.LITE, unavailable.selectedBackend)
        assertEquals(KugouRoutingPolicy.PreferenceBasedNewOperation, unavailable.routingPolicy)
        assertEquals(KugouRouteUnavailableReason.PROVIDER_EVIDENCE_UNAVAILABLE, unavailable.reason)
        assertNull(liteDescriptor.profileId)
        assertNotEquals(KugouBackend.STANDARD, unavailable.selectedBackend)
    }

    @Test
    fun capturedReadyBinding_remainsImmutable_whenLaterRoutingInputChanges() {
        val registry = TestCapabilityRegistry(
            specs = mapOf(
                KugouCapability.SEARCH_SONGS to KugouCapabilityRouteSpec(
                    capability = KugouCapability.SEARCH_SONGS,
                    routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
                ),
            ),
            descriptors = mapOf(
                key(KugouCapability.SEARCH_SONGS, KugouBackend.STANDARD) to standardSearchDescriptor(),
                key(KugouCapability.SEARCH_SONGS, KugouBackend.LITE) to KugouCapabilityDescriptor(
                    capability = KugouCapability.SEARCH_SONGS,
                    backend = KugouBackend.LITE,
                    providerEvidence = KugouProviderEvidenceEligibility.UNAVAILABLE,
                    implementationStatus = KugouImplementationStatus.NOT_IMPLEMENTED,
                    authenticationRequirement = KugouAuthenticationRequirement.UNRESOLVED,
                    runtimeAvailability = KugouRuntimeAvailability.UNAVAILABLE,
                    profileId = null,
                ),
            ),
        )
        val router = KugouCapabilityRouter(registry)

        val first = router.route(KugouCapability.SEARCH_SONGS, KugouBackend.STANDARD) as KugouRouteOutcome.Ready
        val later = router.route(KugouCapability.SEARCH_SONGS, KugouBackend.LITE)

        assertTrue(later is KugouRouteOutcome.Unavailable)
        assertEquals(KugouBackend.STANDARD, first.binding.requestedBackend)
        assertEquals(KugouBackend.STANDARD, first.binding.actualBackend)
        assertEquals(KugouRequestProfiles.STANDARD_MAIN_1005_20489.id, first.binding.profileId)
    }

    @Test
    fun productionRecognitionRoute_isFixedStandard_forBothRequestedPreferences() {
        val registry = KugouRepositoryRegistry()
        val router = KugouCapabilityRouter(registry)

        listOf(KugouBackend.STANDARD, KugouBackend.LITE).forEach { requested ->
            val ready = router.route(
                capability = KugouCapability.RECOGNIZE_AUDIO,
                requestedBackend = requested,
            ) as KugouRouteOutcome.Ready

            assertEquals(requested, ready.binding.requestedBackend)
            assertEquals(KugouBackend.STANDARD, ready.binding.actualBackend)
            assertEquals(
                KugouRoutingPolicy.FixedBackend(KugouBackend.STANDARD),
                ready.binding.routingPolicy,
            )
            assertEquals(
                KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id,
                ready.binding.profileId,
            )
        }

        val standard = registry.descriptor(KugouCapability.RECOGNIZE_AUDIO, KugouBackend.STANDARD)!!
        assertEquals(KugouProviderEvidenceEligibility.ACCEPTED, standard.providerEvidence)
        assertEquals(KugouImplementationStatus.IMPLEMENTED, standard.implementationStatus)
        assertEquals(KugouAuthenticationRequirement.ANONYMOUS, standard.authenticationRequirement)
        assertEquals(KugouRuntimeAvailability.AVAILABLE, standard.runtimeAvailability)

        val lite = registry.descriptor(KugouCapability.RECOGNIZE_AUDIO, KugouBackend.LITE)!!
        assertEquals(KugouProviderEvidenceEligibility.ACCEPTED, lite.providerEvidence)
        assertEquals(KugouImplementationStatus.NOT_IMPLEMENTED, lite.implementationStatus)
        assertEquals(KugouRuntimeAvailability.UNAVAILABLE, lite.runtimeAvailability)
        assertNull(registry.recognitionRemoteDataSource(KugouBackend.LITE))
    }

    private fun standardSearchDescriptor() = KugouCapabilityDescriptor(
        capability = KugouCapability.SEARCH_SONGS,
        backend = KugouBackend.STANDARD,
        providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
        implementationStatus = KugouImplementationStatus.IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.ANONYMOUS,
        runtimeAvailability = KugouRuntimeAvailability.AVAILABLE,
        profileId = KugouRequestProfiles.STANDARD_MAIN_1005_20489.id,
    )

    private class TestCapabilityRegistry(
        private val specs: Map<KugouCapability, KugouCapabilityRouteSpec>,
        private val descriptors: Map<Pair<KugouCapability, KugouBackend>, KugouCapabilityDescriptor>,
    ) : KugouCapabilityRegistry {
        override fun routeSpec(capability: KugouCapability): KugouCapabilityRouteSpec? = specs[capability]

        override fun descriptor(
            capability: KugouCapability,
            backend: KugouBackend,
        ): KugouCapabilityDescriptor? = descriptors[key(capability, backend)]
    }

    private companion object {
        fun key(capability: KugouCapability, backend: KugouBackend) = capability to backend
    }
}
