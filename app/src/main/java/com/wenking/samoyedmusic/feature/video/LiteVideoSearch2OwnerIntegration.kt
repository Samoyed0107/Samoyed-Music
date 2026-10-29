package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvOwnerState
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRequest
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRightsDecision
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRightsPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSessionOwner
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvTransport
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoOriginalForegroundRightsPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProductionAuthorityRegistry
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealDispatcher
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.feature.search.LiteVideoSearch2EpochContext
import com.wenking.samoyedmusic.feature.search.LiteVideoSearch2OwnerBinding
import com.wenking.samoyedmusic.feature.search.LiteVideoSearch2Occurrence
import com.wenking.samoyedmusic.feature.search.LiteVideoSearch2RouteCandidate
import com.wenking.samoyedmusic.feature.search.hasCoherentTypedIdentity
import com.wenking.samoyedmusic.feature.search.ownerBindingOrNull

/**
 * Gate between Search2 routing and the accepted Lite MV Session Owner.
 *
 * Production remains fail-closed until a current, separately qualified Lite 5.2.9 playback
 * authority exists. When present, the default composition uses the real D/P/S dispatcher and can
 * expose the same Owner occurrence to the foreground source repository without a second dispatch.
 */
internal fun interface LiteVideoSearch2DispatchAdmission {
    fun admit(binding: LiteVideoSearch2OwnerBinding): Boolean

    companion object {
        val OfflineOnly = LiteVideoSearch2DispatchAdmission { false }

        fun currentReal(authorityProvider: LiteVideoRealPlaybackAuthorityProvider) =
            LiteVideoSearch2DispatchAdmission { binding ->
                authorityProvider.current()?.matches(binding.selection) == true
            }
    }
}

internal sealed interface LiteVideoSearch2IntegrationState {
    data object Idle : LiteVideoSearch2IntegrationState
    data class AwaitingRenditionRole(
        val candidates: List<LiteVideoSearch2RouteCandidate>,
        val epochContext: LiteVideoSearch2EpochContext,
    ) : LiteVideoSearch2IntegrationState
    data class Unavailable(val binding: LiteVideoSearch2OwnerBinding) : LiteVideoSearch2IntegrationState
    data class OwnerActive(
        val binding: LiteVideoSearch2OwnerBinding,
        val request: LiteVideoMvRequest,
    ) : LiteVideoSearch2IntegrationState
    data object Disposed : LiteVideoSearch2IntegrationState
}

internal class LiteVideoSearch2OwnerIntegration(
    transport: LiteVideoMvTransport,
    rightsPolicy: LiteVideoMvRightsPolicy = LiteVideoOriginalForegroundRightsPolicy,
    private val dispatchAdmission: LiteVideoSearch2DispatchAdmission =
        LiteVideoSearch2DispatchAdmission.OfflineOnly,
    private val realAuthorityProvider: LiteVideoRealPlaybackAuthorityProvider? = null,
) {
    private val owner = LiteVideoMvSessionOwner(transport, rightsPolicy)
    private var disposed = false
    private var currentBinding: LiteVideoSearch2OwnerBinding? = null
    private var state: LiteVideoSearch2IntegrationState = LiteVideoSearch2IntegrationState.Idle
    private var lastRetryOccurrence = 0L
    private var lastSelectionOccurrence = 0L
    private var lastNavigationOccurrence = 0L
    private var nextOwnedSelectionOccurrence = 0L
    private var nextOwnedNavigationOccurrence = 0L
    private var operationRevision = 0L
    private var authoritativeBackend: KugouBackend? = null
    private var authoritativeEpochContext: LiteVideoSearch2EpochContext? = null
    private var authorityEpochRefreshRequired = false

    fun snapshot(): LiteVideoSearch2IntegrationState = state

    fun ownerSnapshot(): LiteVideoMvOwnerState = owner.snapshot()

    /**
     * Shared-player bridge for exactly the currently opened Search2 occurrence. The repository
     * reuses this integration's Owner Pending/Candidate state; it does not mint another D/P/S run.
     */
    fun currentForegroundSourceRepository(
        cancelPreparedPlayback: () -> Unit,
    ): LiteVideoForegroundSessionSourceRepository? {
        val binding = currentBinding ?: return null
        if (!binding.hasCoherentTypedIdentity() || !matchesBindingAuthority(binding)) return null
        val provider = realAuthorityProvider ?: return null
        if (provider.current()?.matches(binding.selection) != true) return null
        return LiteVideoForegroundSessionSourceRepository(
            liteOwner = owner,
            selection = binding.selection,
            authority = {
                provider.current()?.let { current ->
                    LiteVideoCurrentSessionAuthority(
                        backend = current.deviceContext.backend,
                        endpointProfile = current.deviceContext.endpointProfile,
                        namespace = current.namespace,
                        namespaceEpoch = current.namespaceEpoch,
                        credentialSubject = current.credentialSubject,
                        credentialEpoch = current.credentialEpoch,
                    )
                }
            },
            cancelPreparedPlayback = cancelPreparedPlayback,
        )
    }

    /**
     * Production Search2 delivers routed candidates here exactly once per accepted remote result.
     * No rendition role is inferred and no Owner request is created. This remains an inactive,
     * fail-closed capability state until a future shared Video action supplies an explicit role.
     */
    fun observeSearch2Candidates(
        observedBackend: KugouBackend,
        epochContext: LiteVideoSearch2EpochContext,
        candidates: List<LiteVideoSearch2RouteCandidate>,
    ): LiteVideoSearch2IntegrationState {
        check(!disposed) { "Lite Search2 VIDEO-1 integration was disposed" }
        if (!matchesAuthority(observedBackend, epochContext)) return state
        val accepted = candidates.filter { candidate ->
            candidate.selectedBackend == KugouBackend.LITE &&
                candidate.searchProfileId ==
                    com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
                        .ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id
        }
        if (observedBackend != KugouBackend.LITE || accepted.isEmpty()) {
            if (state !is LiteVideoSearch2IntegrationState.Idle || currentBinding != null) {
                retireOperation()
            }
            return state
        }
        val next = LiteVideoSearch2IntegrationState.AwaitingRenditionRole(
            candidates = accepted,
            epochContext = epochContext,
        )
        if (currentBinding == null && state == next) return state
        retireOperation()
        state = next
        return state
    }

    /**
     * Pagination append expands Search2 candidates without changing foreground authority.
     * Active owner/session stays authoritative; an idle awaiting list may accept new rows.
     */
    fun updateAvailableCandidatesWithoutRetiringActiveSession(
        observedBackend: KugouBackend,
        epochContext: LiteVideoSearch2EpochContext,
        candidates: List<LiteVideoSearch2RouteCandidate>,
    ): LiteVideoSearch2IntegrationState {
        check(!disposed) { "Lite Search2 VIDEO-1 integration was disposed" }
        if (!matchesAuthority(observedBackend, epochContext)) return state
        val accepted = candidates.filter { candidate ->
            candidate.selectedBackend == KugouBackend.LITE &&
                candidate.searchProfileId ==
                    com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
                        .ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id
        }
        if (observedBackend != KugouBackend.LITE || accepted.isEmpty()) return state
        if (currentBinding != null) return state
        val awaiting = state as? LiteVideoSearch2IntegrationState.AwaitingRenditionRole ?: return state
        val next = LiteVideoSearch2IntegrationState.AwaitingRenditionRole(accepted, epochContext)
        if (awaiting != next) state = next
        return state
    }

    /** Occurrences are minted only after an explicit candidate + rendition choice exists. */
    fun openCandidate(
        candidate: LiteVideoSearch2RouteCandidate,
        role: com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole,
    ): LiteVideoSearch2IntegrationState {
        check(!disposed) { "Lite Search2 VIDEO-1 integration was disposed" }
        val awaiting = state as? LiteVideoSearch2IntegrationState.AwaitingRenditionRole ?: return state
        if (candidate !in awaiting.candidates) return state
        nextOwnedSelectionOccurrence = Math.addExact(nextOwnedSelectionOccurrence, 1L)
        nextOwnedNavigationOccurrence = Math.addExact(nextOwnedNavigationOccurrence, 1L)
        val binding = candidate.ownerBindingOrNull(
            role = role,
            epochContext = awaiting.epochContext,
            occurrence = LiteVideoSearch2Occurrence(
                selectionOccurrence = nextOwnedSelectionOccurrence,
                navigationOccurrence = nextOwnedNavigationOccurrence,
            ),
        ) ?: return state
        return open(binding)
    }

    /**
     * Explicit selection/navigation occurrence is the recomposition fence. Re-observing the same
     * occurrence is a no-op; a real repeated selection must carry a fresh occurrence.
     */
    fun open(binding: LiteVideoSearch2OwnerBinding): LiteVideoSearch2IntegrationState {
        check(!disposed) { "Lite Search2 VIDEO-1 integration was disposed" }
        if (!binding.hasCoherentTypedIdentity()) return state
        if (!admitBindingAuthority(binding)) return state
        if (currentBinding == binding) return state
        val occurrence = binding.occurrence
        if (
            occurrence.selectionOccurrence <= lastSelectionOccurrence ||
            occurrence.navigationOccurrence <= lastNavigationOccurrence
        ) {
            return state
        }
        currentBinding?.let { owner.invalidate() }
        currentBinding = binding
        lastSelectionOccurrence = occurrence.selectionOccurrence
        lastNavigationOccurrence = occurrence.navigationOccurrence
        nextOwnedSelectionOccurrence = maxOf(nextOwnedSelectionOccurrence, occurrence.selectionOccurrence)
        nextOwnedNavigationOccurrence = maxOf(nextOwnedNavigationOccurrence, occurrence.navigationOccurrence)
        lastRetryOccurrence = 0L
        val revision = bumpRevision()
        val admitted = dispatchAdmission.admit(binding)
        if (!isAuthoritative(revision, binding)) return state
        if (!admitted) {
            state = LiteVideoSearch2IntegrationState.Unavailable(binding)
            return state
        }
        val request = owner.select(binding.selection)
        if (!isAuthoritative(revision, binding)) return state
        state = LiteVideoSearch2IntegrationState.OwnerActive(binding, request)
        return state
    }

    /**
     * Retry occurrence is caller-owned and monotonic. Duplicate UI/recomposition delivery cannot
     * create another request; a genuinely fresh retry produces a fresh Session Owner operation.
     */
    fun retry(retryOccurrence: Long): LiteVideoSearch2IntegrationState {
        check(!disposed) { "Lite Search2 VIDEO-1 integration was disposed" }
        require(retryOccurrence > 0L)
        val binding = currentBinding ?: return state
        if (!binding.hasCoherentTypedIdentity() || !matchesBindingAuthority(binding)) return state
        if (retryOccurrence <= lastRetryOccurrence) return state
        lastRetryOccurrence = retryOccurrence
        val revision = bumpRevision()
        val admitted = dispatchAdmission.admit(binding)
        if (!isAuthoritative(revision, binding)) return state
        if (!admitted) {
            owner.invalidate()
            if (!isAuthoritative(revision, binding)) return state
            state = LiteVideoSearch2IntegrationState.Unavailable(binding)
            return state
        }
        val request = owner.retry()
        if (!isAuthoritative(revision, binding)) return state
        state = request
            ?.let { LiteVideoSearch2IntegrationState.OwnerActive(binding, it) }
            ?: LiteVideoSearch2IntegrationState.Unavailable(binding)
        return state
    }

    /** Backend changes must retire the Lite operation before another backend route can act. */
    fun onBackendChanged(backend: KugouBackend) {
        if (disposed) return
        val changed = authoritativeBackend != backend
        authoritativeBackend = backend
        if (changed) {
            authorityEpochRefreshRequired = true
            retireOperation()
        } else if (backend != KugouBackend.LITE && currentBinding != null) {
            retireOperation()
        }
    }

    /** Namespace/credential epoch changes retire the operation rather than retagging it. */
    fun onEpochChanged(context: LiteVideoSearch2EpochContext) {
        if (disposed) return
        val changed = authoritativeEpochContext != null && authoritativeEpochContext != context
        authoritativeEpochContext = context
        authorityEpochRefreshRequired = false
        if (changed) {
            retireOperation()
            return
        }
        val binding = currentBinding
        if (binding != null && bindingEpoch(binding) != context) {
            retireOperation()
            return
        }
        val awaiting = state as? LiteVideoSearch2IntegrationState.AwaitingRenditionRole
        if (awaiting != null && awaiting.epochContext != context) {
            retireOperation()
        }
    }

    /** Route disposal/new incompatible navigation authority invalidates callbacks synchronously. */
    fun invalidate() {
        if (disposed) return
        retireOperation()
    }

    fun dispose() {
        if (disposed) return
        bumpRevision()
        owner.dispose()
        currentBinding = null
        lastRetryOccurrence = 0L
        disposed = true
        state = LiteVideoSearch2IntegrationState.Disposed
    }

    private fun admitBindingAuthority(binding: LiteVideoSearch2OwnerBinding): Boolean {
        val epoch = bindingEpoch(binding)
        if (authorityEpochRefreshRequired) return false
        if (authoritativeBackend == null) authoritativeBackend = binding.selectedBackend
        if (authoritativeEpochContext == null) authoritativeEpochContext = epoch
        return matchesBindingAuthority(binding)
    }

    private fun matchesBindingAuthority(binding: LiteVideoSearch2OwnerBinding): Boolean =
        !authorityEpochRefreshRequired &&
            authoritativeBackend == binding.selectedBackend &&
            authoritativeEpochContext == bindingEpoch(binding)

    private fun matchesAuthority(
        backend: KugouBackend,
        context: LiteVideoSearch2EpochContext,
    ): Boolean =
        !authorityEpochRefreshRequired &&
            authoritativeBackend == backend &&
            authoritativeEpochContext == context

    private fun bindingEpoch(binding: LiteVideoSearch2OwnerBinding) =
        LiteVideoSearch2EpochContext(
            namespace = binding.selection.namespace,
            namespaceEpoch = binding.selection.namespaceEpoch,
            credentialSubject = binding.selection.credentialSubject,
            credentialEpoch = binding.selection.credentialEpoch,
        )

    private fun isAuthoritative(revision: Long, binding: LiteVideoSearch2OwnerBinding): Boolean =
        !disposed &&
            operationRevision == revision &&
            currentBinding == binding &&
            matchesBindingAuthority(binding)

    private fun retireOperation() {
        bumpRevision()
        owner.invalidate()
        currentBinding = null
        lastRetryOccurrence = 0L
        state = LiteVideoSearch2IntegrationState.Idle
    }

    private fun bumpRevision(): Long {
        operationRevision = Math.addExact(operationRevision, 1L)
        return operationRevision
    }
}

internal fun defaultLiteVideoSearch2OwnerIntegration(): LiteVideoSearch2OwnerIntegration {
    val authority = LiteVideoProductionAuthorityRegistry
    return LiteVideoSearch2OwnerIntegration(
        transport = LiteVideoRealDispatcher(authority),
        dispatchAdmission = LiteVideoSearch2DispatchAdmission.currentReal(authority),
        realAuthorityProvider = authority,
    )
}
