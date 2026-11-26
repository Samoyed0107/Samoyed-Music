package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend

internal enum class KugouCapability {
    SEARCH_SONGS,
    SEARCH_VIDEOS,
    SEARCH_ALBUMS,
    SEARCH_PUBLIC_PLAYLISTS,
    SEARCH_ARTISTS,
    RECOGNIZE_AUDIO,
    READ_ACCOUNT_MEMBERSHIP,
}

internal enum class KugouProviderEvidenceEligibility {
    ACCEPTED,
    UNAVAILABLE,
}

internal enum class KugouImplementationStatus {
    IMPLEMENTED,
    NOT_IMPLEMENTED,
}

internal enum class KugouAuthenticationRequirement {
    ANONYMOUS,
    AUTHENTICATED,
    UNRESOLVED,
}

internal enum class KugouRuntimeAvailability {
    AVAILABLE,
    UNAVAILABLE,
}

internal sealed interface KugouRoutingPolicy {
    data class FixedBackend(val backend: KugouBackend) : KugouRoutingPolicy

    object PreferenceBasedNewOperation : KugouRoutingPolicy
}

internal data class KugouCapabilityRouteSpec(
    val capability: KugouCapability,
    val routingPolicy: KugouRoutingPolicy,
)

internal data class KugouCapabilityDescriptor(
    val capability: KugouCapability,
    val backend: KugouBackend,
    val providerEvidence: KugouProviderEvidenceEligibility,
    val implementationStatus: KugouImplementationStatus,
    val authenticationRequirement: KugouAuthenticationRequirement,
    val runtimeAvailability: KugouRuntimeAvailability,
    val profileId: KugouRequestProfileId?,
) {
    init {
        require(profileId == null || profileId.backend == backend) {
            "Kugou capability descriptor profile backend must match its actual backend."
        }
    }
}

internal interface KugouCapabilityRegistry {
    fun routeSpec(capability: KugouCapability): KugouCapabilityRouteSpec?

    fun descriptor(
        capability: KugouCapability,
        backend: KugouBackend,
    ): KugouCapabilityDescriptor?
}

internal enum class KugouRouteUnavailableReason {
    ROUTE_NOT_DECLARED,
    PROVIDER_EVIDENCE_UNAVAILABLE,
    IMPLEMENTATION_UNAVAILABLE,
    AUTH_REQUIREMENT_UNRESOLVED,
    RUNTIME_UNAVAILABLE,
    PROFILE_UNAVAILABLE,
}

internal data class KugouOperationRouteBinding(
    val capability: KugouCapability,
    val requestedBackend: KugouBackend,
    val actualBackend: KugouBackend,
    val profileId: KugouRequestProfileId,
    val routingPolicy: KugouRoutingPolicy,
)

internal sealed interface KugouRouteOutcome {
    data class Ready(
        val binding: KugouOperationRouteBinding,
    ) : KugouRouteOutcome

    data class Unavailable(
        val capability: KugouCapability,
        val requestedBackend: KugouBackend,
        val selectedBackend: KugouBackend?,
        val routingPolicy: KugouRoutingPolicy?,
        val reason: KugouRouteUnavailableReason,
        val descriptor: KugouCapabilityDescriptor? = null,
    ) : KugouRouteOutcome
}

internal class KugouCapabilityRouter(
    private val registry: KugouCapabilityRegistry,
) {
    fun route(
        capability: KugouCapability,
        requestedBackend: KugouBackend,
    ): KugouRouteOutcome {
        val spec = registry.routeSpec(capability)
            ?: return unavailable(
                capability = capability,
                requestedBackend = requestedBackend,
                selectedBackend = null,
                routingPolicy = null,
                reason = KugouRouteUnavailableReason.ROUTE_NOT_DECLARED,
            )
        require(spec.capability == capability) {
            "Kugou route spec capability must match the requested capability."
        }

        val selectedBackend = when (val policy = spec.routingPolicy) {
            is KugouRoutingPolicy.FixedBackend -> policy.backend
            KugouRoutingPolicy.PreferenceBasedNewOperation -> requestedBackend
        }
        val descriptor = registry.descriptor(capability, selectedBackend)
            ?: return unavailable(
                capability = capability,
                requestedBackend = requestedBackend,
                selectedBackend = selectedBackend,
                routingPolicy = spec.routingPolicy,
                reason = KugouRouteUnavailableReason.ROUTE_NOT_DECLARED,
            )
        require(descriptor.capability == capability && descriptor.backend == selectedBackend) {
            "Kugou capability descriptor must match its requested capability/backend key."
        }

        if (descriptor.providerEvidence != KugouProviderEvidenceEligibility.ACCEPTED) {
            return unavailable(
                capability,
                requestedBackend,
                selectedBackend,
                spec.routingPolicy,
                KugouRouteUnavailableReason.PROVIDER_EVIDENCE_UNAVAILABLE,
                descriptor,
            )
        }
        if (descriptor.implementationStatus != KugouImplementationStatus.IMPLEMENTED) {
            return unavailable(
                capability,
                requestedBackend,
                selectedBackend,
                spec.routingPolicy,
                KugouRouteUnavailableReason.IMPLEMENTATION_UNAVAILABLE,
                descriptor,
            )
        }
        if (descriptor.authenticationRequirement == KugouAuthenticationRequirement.UNRESOLVED) {
            return unavailable(
                capability,
                requestedBackend,
                selectedBackend,
                spec.routingPolicy,
                KugouRouteUnavailableReason.AUTH_REQUIREMENT_UNRESOLVED,
                descriptor,
            )
        }
        if (descriptor.runtimeAvailability != KugouRuntimeAvailability.AVAILABLE) {
            return unavailable(
                capability,
                requestedBackend,
                selectedBackend,
                spec.routingPolicy,
                KugouRouteUnavailableReason.RUNTIME_UNAVAILABLE,
                descriptor,
            )
        }
        val profileId = descriptor.profileId
            ?: return unavailable(
                capability,
                requestedBackend,
                selectedBackend,
                spec.routingPolicy,
                KugouRouteUnavailableReason.PROFILE_UNAVAILABLE,
                descriptor,
            )

        return KugouRouteOutcome.Ready(
            KugouOperationRouteBinding(
                capability = capability,
                requestedBackend = requestedBackend,
                actualBackend = selectedBackend,
                profileId = profileId,
                routingPolicy = spec.routingPolicy,
            ),
        )
    }

    private fun unavailable(
        capability: KugouCapability,
        requestedBackend: KugouBackend,
        selectedBackend: KugouBackend?,
        routingPolicy: KugouRoutingPolicy?,
        reason: KugouRouteUnavailableReason,
        descriptor: KugouCapabilityDescriptor? = null,
    ) = KugouRouteOutcome.Unavailable(
        capability = capability,
        requestedBackend = requestedBackend,
        selectedBackend = selectedBackend,
        routingPolicy = routingPolicy,
        reason = reason,
        descriptor = descriptor,
    )
}
