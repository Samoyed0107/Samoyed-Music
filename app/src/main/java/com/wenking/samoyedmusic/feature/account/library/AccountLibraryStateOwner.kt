package com.wenking.samoyedmusic.feature.account.library

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.PrivateDataAuthority
import com.wenking.samoyedmusic.feature.account.auth.privateDataAuthority
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface AccountLibraryState {
    data object Idle : AccountLibraryState
    data object Loading : AccountLibraryState
    data class Content(
        val snapshot: AccountLibrarySnapshot,
        val memberships: Map<String, AccountPlaylistMembershipState> = emptyMap(),
        val isRefreshing: Boolean = false,
        val refreshFailure: AccountReadFailure? = null,
    ) : AccountLibraryState
    data object Empty : AccountLibraryState
    data class Error(val failure: AccountReadFailure) : AccountLibraryState
}

sealed interface AccountPlaylistMembershipState {
    data object Loading : AccountPlaylistMembershipState
    data class Content(val snapshot: AccountPlaylistTrackSnapshot) : AccountPlaylistMembershipState
    data object Empty : AccountPlaylistMembershipState
    data class Error(val failure: AccountReadFailure) : AccountPlaylistMembershipState
}

@Stable
class AccountLibraryStateOwner(
    private val repository: AccountReadRepository = KugouAccountReadRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
    private val diagnosticSink: AccountMembershipDiagnosticSink = ::logAccountMembershipDiagnostic,
    private val onTerminalAuthorizationFailure: (AuthenticatedRequestContext, AccountReadFailure) -> Unit = { _, _ -> },
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) : ViewModel() {
    private val libraryRequestGeneration = AtomicLong(0L)
    private val committedSnapshotGeneration = AtomicLong(0L)
    private val membershipRequestGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val membershipInFlightSnapshotGenerations = ConcurrentHashMap<String, Long>()
    private val membershipInvalidationRevisions = mutableStateMapOf<String, Long>()
    private data class LibraryRequest(
        val authority: PrivateDataAuthority,
        val generation: Long,
    )

    private var boundAuthority: PrivateDataAuthority? = null
    private var inFlightRequest: LibraryRequest? = null
    private var terminalAuthorizationReportedAuthority: PrivateDataAuthority? = null
    private var lastSuccessfulRootReadAtMillis: Long? = null

    var state: AccountLibraryState by mutableStateOf(AccountLibraryState.Idle)
        private set

    fun refreshAuthBinding() {
        val authority = currentContext()?.privateDataAuthority()
        if (authority == boundAuthority) return
        libraryRequestGeneration.incrementAndGet()
        committedSnapshotGeneration.incrementAndGet()
        boundAuthority = authority
        inFlightRequest = null
        terminalAuthorizationReportedAuthority = null
        membershipInvalidationRevisions.clear()
        lastSuccessfulRootReadAtMillis = null
        state = AccountLibraryState.Idle
    }

    fun membershipInvalidationRevision(providerListId: String): Long =
        membershipInvalidationRevisions[providerListId] ?: 0L

    /** Successful writes invalidate cached membership even when list IDs remain unchanged. */
    fun refreshAfterMutation(result: AccountWritePublishedResult? = null) {
        val content = state as? AccountLibraryState.Content
        var mutationSignaledProviderListIds: Set<String> = emptySet()
        if (boundAuthority != null && currentContext()?.privateDataAuthority() == boundAuthority) {
            // A mutation also invalidates an in-flight root read when no Content is visible.
            // Otherwise refresh() would single-flight against a stale root and never reload.
            libraryRequestGeneration.incrementAndGet()
            committedSnapshotGeneration.incrementAndGet()
            inFlightRequest = null
            if (content != null) {
                val affectedIds = mutationAffectedProviderListIds(content, result)
                val transition = invalidateMembershipsForMutation(content, affectedIds)
                mutationSignaledProviderListIds = transition.signaledProviderListIds
                state = transition.content
            }
        }
        refresh(mutationSignaledProviderListIds)
    }

    /**
     * Navigation should not invalidate an authoritative Root and all membership
     * reads on every My -> detail -> My transition. Explicit refresh, mutation
     * reconciliation, and authority change still bypass this interval.
     */
    fun refreshIfStale(maxAgeMillis: Long = 60_000L) {
        require(maxAgeMillis >= 0)
        val context = currentContext() ?: return
        val authority = context.privateDataAuthority()
        if (authority != boundAuthority) {
            refreshAuthBinding()
            refresh()
            return
        }
        if (inFlightRequest?.authority == authority) return
        val lastRead = lastSuccessfulRootReadAtMillis
        val now = nowMillis()
        if ((state is AccountLibraryState.Content || state == AccountLibraryState.Empty) &&
            lastRead != null && now >= lastRead && now - lastRead < maxAgeMillis
        ) return
        refresh()
    }

    fun refresh() {
        refresh(emptySet())
    }

    private fun refresh(rootStartAlreadySignaledProviderListIds: Set<String>) {
        val context = currentContext()
        if (context == null) {
            refreshAuthBinding()
            state = AccountLibraryState.Idle
            return
        }
        loadInternal(context, rootStartAlreadySignaledProviderListIds)
    }

    fun load(context: AuthenticatedRequestContext) {
        loadInternal(context, emptySet())
    }

    private fun loadInternal(
        context: AuthenticatedRequestContext,
        rootStartAlreadySignaledProviderListIds: Set<String>,
    ) {
        val authority = context.privateDataAuthority()
        if (currentContext()?.privateDataAuthority() != authority) {
            refreshAuthBinding()
            return
        }
        if (inFlightRequest?.authority == authority) return
        val previousContent = (state as? AccountLibraryState.Content)
            ?.takeIf { matchesSnapshot(context, it.snapshot) && boundAuthority == authority }
            ?.let { content ->
                // A root refresh invalidates prior membership requests. Never retain a Loading
                // without a corresponding in-flight request in the new snapshot generation.
                content.copy(memberships = content.memberships.filterValues {
                    it != AccountPlaylistMembershipState.Loading
                })
            }
        val loadingState = previousContent?.copy(isRefreshing = true, refreshFailure = null)
            ?: AccountLibraryState.Loading
        val requestGeneration = libraryRequestGeneration.incrementAndGet()
        advanceSnapshotGenerationAndSignalInvalidatedMemberships(
            publicationState = loadingState,
            authority = authority,
            alreadySignaledProviderListIds = rootStartAlreadySignaledProviderListIds,
        )
        boundAuthority = authority
        val request = LibraryRequest(authority, requestGeneration)
        inFlightRequest = request
        state = loadingState
        (requestScope ?: viewModelScope).launch {
            try {
                val result = repository.readPlaylists(context)
                if (
                    result is AccountReadResult.Failure &&
                    deliverTerminalAuthorizationFailureIfCurrent(context, result.failure)
                ) return@launch
                if (libraryRequestGeneration.get() != requestGeneration || !isCurrent(context)) return@launch
                if (result is AccountReadResult.Failure && result.failure == AccountReadFailure.StaleSession) {
                    committedSnapshotGeneration.incrementAndGet()
                    // A local stale-session/409 result is not presentation data. Keep an initial
                    // load pending until the Auth gate publishes the real authority transition;
                    // if private content was already visible, hide it immediately.
                    state = AccountLibraryState.Error(AccountReadFailure.StaleSession)
                    return@launch
                }
                val publicationState = when (result) {
                    is AccountReadResult.Failure -> previousContent?.copy(
                        isRefreshing = false,
                        refreshFailure = result.failure,
                    ) ?: AccountLibraryState.Error(result.failure)
                    is AccountReadResult.Success -> {
                        if (result.value.accountIdentity != context.accountIdentity ||
                            result.value.sessionGeneration != context.sessionGeneration
                        ) {
                            previousContent?.copy(
                                isRefreshing = false,
                                refreshFailure = AccountReadFailure.InvalidResponse,
                            ) ?: AccountLibraryState.Error(AccountReadFailure.InvalidResponse)
                        } else if (result.value.playlists.isEmpty() && result.value.favorites == null) {
                            AccountLibraryState.Empty
                        } else {
                            AccountLibraryState.Content(
                                snapshot = result.value,
                                memberships = previousContent?.memberships
                                    .orEmpty()
                                    .filterKeys { listId ->
                                        val before = previousContent?.snapshot?.membershipDefinition(listId)
                                        val after = result.value.membershipDefinition(listId)
                                        before != null && after != null &&
                                            before.providerListVersion == after.providerListVersion &&
                                            before.trackCount == after.trackCount &&
                                            before.providerType == after.providerType
                                    }
                                    .filterValues { it != AccountPlaylistMembershipState.Loading },
                            )
                        }
                    }
                }
                if (result is AccountReadResult.Success &&
                    (publicationState is AccountLibraryState.Content || publicationState == AccountLibraryState.Empty)
                ) lastSuccessfulRootReadAtMillis = nowMillis()
                advanceSnapshotGenerationAndSignalInvalidatedMemberships(publicationState, authority)
                state = publicationState
            } finally {
                if (inFlightRequest == request) inFlightRequest = null
            }
        }
    }

    fun loadMembership(providerListId: String) {
        loadMembershipInternal(providerListId, retryOnly = false)
    }

    fun retryMembership(providerListId: String) {
        loadMembershipInternal(providerListId, retryOnly = true)
    }

    private fun loadMembershipInternal(providerListId: String, retryOnly: Boolean) {
        if (providerListId.isBlank()) return
        val content = state as? AccountLibraryState.Content ?: return
        if (!content.snapshot.containsProviderListId(providerListId)) return
        if (retryOnly && content.memberships[providerListId] !is AccountPlaylistMembershipState.Error) return
        val context = currentContext() ?: return
        if (!matchesSnapshot(context, content.snapshot)) return
        val membership = content.snapshot.playlists.firstOrNull { it.providerListId == providerListId }
            ?: content.snapshot.favorites?.takeIf { it.providerListId == providerListId }
            ?: return
        val listKind = if (membership.systemKind == AccountPlaylistSystemKind.Favorites) {
            AccountMembershipListKind.FAVORITES
        } else {
            AccountMembershipListKind.ORDINARY
        }
        val diagnosticContext = newAccountMembershipDiagnosticContext(listKind)
        val providerType = membership.providerType ?: run {
                runCatching {
                    diagnosticSink(
                        AccountMembershipDiagnostic(
                            attemptCorrelationId = diagnosticContext.attemptCorrelationId,
                            listKind = diagnosticContext.listKind,
                            failReason = AccountMembershipFailReason.PROVIDER_TYPE_NOT_IN_SNAPSHOT,
                        ),
                    )
                }
                state = content.copy(
                    memberships = content.memberships + (providerListId to AccountPlaylistMembershipState.Error(AccountReadFailure.InvalidResponse)),
                )
                return
            }
        val snapshotGeneration = committedSnapshotGeneration.get()
        if (!claimMembershipInFlight(providerListId, snapshotGeneration)) return

        val generation = membershipRequestGenerations
            .computeIfAbsent(providerListId) { AtomicLong(0L) }
            .incrementAndGet()
        state = content.copy(memberships = content.memberships + (providerListId to AccountPlaylistMembershipState.Loading))
        (requestScope ?: viewModelScope).launch {
            try {
                val result = repository.readPlaylistMembership(context, providerListId, providerType, diagnosticContext)
                if (
                    result is AccountReadResult.Failure &&
                    deliverTerminalAuthorizationFailureIfCurrent(context, result.failure)
                ) return@launch
                val latestGeneration = membershipRequestGenerations[providerListId]?.get()
                if (latestGeneration != generation ||
                    committedSnapshotGeneration.get() != snapshotGeneration || !isCurrent(context)
                ) return@launch
                // A finished StaleSession read cannot leave Loading without an active request.
                // Preserve this as a recoverable error; the auth gate still owns authority changes.
                val currentContent = state as? AccountLibraryState.Content ?: return@launch
                if (!matchesSnapshot(context, currentContent.snapshot)) return@launch
                if (!currentContent.snapshot.containsProviderListId(providerListId)) return@launch
                val membershipState = when (result) {
                    is AccountReadResult.Failure -> AccountPlaylistMembershipState.Error(result.failure)
                    is AccountReadResult.Success -> if (result.value.items.isEmpty()) {
                        AccountPlaylistMembershipState.Empty
                    } else {
                        AccountPlaylistMembershipState.Content(result.value)
                    }
                }
                state = currentContent.copy(
                    memberships = currentContent.memberships + (providerListId to membershipState),
                )
            } finally {
                membershipInFlightSnapshotGenerations.remove(providerListId, snapshotGeneration)
            }
        }
    }

    private fun claimMembershipInFlight(providerListId: String, snapshotGeneration: Long): Boolean {
        while (true) {
            val existing = membershipInFlightSnapshotGenerations.putIfAbsent(providerListId, snapshotGeneration)
            if (existing == null) return true
            if (existing == snapshotGeneration) return false
            if (membershipInFlightSnapshotGenerations.replace(providerListId, existing, snapshotGeneration)) return true
        }
    }

    private fun advanceSnapshotGenerationAndSignalInvalidatedMemberships(
        publicationState: AccountLibraryState? = null,
        authority: PrivateDataAuthority? = boundAuthority,
        alreadySignaledProviderListIds: Set<String> = emptySet(),
    ): Long {
        val nextGeneration = committedSnapshotGeneration.incrementAndGet()
        val invalidatedProviderListIds = linkedSetOf<String>()
        membershipInFlightSnapshotGenerations.forEach { (providerListId, requestSnapshotGeneration) ->
            if (requestSnapshotGeneration != nextGeneration) {
                invalidatedProviderListIds += providerListId
            }
        }
        val liveContent = state as? AccountLibraryState.Content
        val publishedContent = publicationState as? AccountLibraryState.Content
        if (
            authority != null &&
            currentContext()?.privateDataAuthority() == authority &&
            boundAuthority == authority &&
            liveContent != null &&
            publishedContent != null &&
            matchesSnapshotAuthority(liveContent.snapshot, publishedContent.snapshot)
        ) {
            liveContent.memberships.keys.forEach { providerListId ->
                if (
                    publishedContent.snapshot.containsProviderListId(providerListId) &&
                    !publishedContent.memberships.containsKey(providerListId)
                ) {
                    invalidatedProviderListIds += providerListId
                }
            }
        }
        invalidatedProviderListIds.removeAll(alreadySignaledProviderListIds)
        signalMembershipInvalidations(invalidatedProviderListIds)
        return nextGeneration
    }

    private data class MembershipInvalidationTransition(
        val content: AccountLibraryState.Content,
        val signaledProviderListIds: Set<String>,
    )

    private fun mutationAffectedProviderListIds(
        content: AccountLibraryState.Content,
        result: AccountWritePublishedResult?,
    ): Set<String>? = when (result) {
        null -> null
        is AccountWritePublishedResult.Single -> when (val outcome = result.outcome) {
            is AccountWriteOutcome.Succeeded -> outcome.providerListId?.let { setOf(it) }
                ?: content.snapshot.favorites?.let { setOf(it.providerListId) }
            else -> null
        }
        is AccountWritePublishedResult.Multi -> result.result.targets
            .filter {
                it.outcome == AccountWriteOutcome.NoOpAlreadySatisfied ||
                    it.outcome is AccountWriteOutcome.Succeeded ||
                    it.outcome is AccountWriteOutcome.Partial
            }
            .mapTo(linkedSetOf()) { it.providerListId }
    }

    private fun invalidateMembershipsForMutation(
        content: AccountLibraryState.Content,
        affectedProviderListIds: Set<String>?,
    ): MembershipInvalidationTransition {
        val signaledProviderListIds = if (affectedProviderListIds == null) {
            // A legacy unscoped invalidation can only prove that currently cached memberships
            // are being discarded. Do not invent invalidations for every known playlist.
            content.memberships.keys.toCollection(linkedSetOf())
        } else {
            // Confirmed write reconciliation provides resource identity. Signal every current,
            // known affected resource even when its membership is already NotLoaded, because a
            // second genuine invalidation must remain observable to a mounted Compose route.
            affectedProviderListIds.filterTo(linkedSetOf()) { providerListId ->
                content.snapshot.containsProviderListId(providerListId)
            }
        }
        signalMembershipInvalidations(signaledProviderListIds)
        val nextMemberships = if (affectedProviderListIds == null) {
            emptyMap()
        } else {
            content.memberships.filterKeys { it !in affectedProviderListIds }
        }
        return MembershipInvalidationTransition(
            content = content.copy(memberships = nextMemberships),
            signaledProviderListIds = signaledProviderListIds,
        )
    }

    private fun signalMembershipInvalidations(providerListIds: Iterable<String>) {
        providerListIds.forEach { providerListId ->
            membershipInvalidationRevisions[providerListId] =
                (membershipInvalidationRevisions[providerListId] ?: 0L) + 1L
        }
    }

    private fun matchesSnapshotAuthority(
        left: AccountLibrarySnapshot,
        right: AccountLibrarySnapshot,
    ): Boolean =
        left.accountIdentity == right.accountIdentity &&
            left.sessionGeneration == right.sessionGeneration

    private fun isCurrent(captured: AuthenticatedRequestContext): Boolean {
        val current = currentContext() ?: return false
        return current.privateDataAuthority() == captured.privateDataAuthority() &&
            boundAuthority == captured.privateDataAuthority()
    }

    private fun deliverTerminalAuthorizationFailureIfCurrent(
        captured: AuthenticatedRequestContext,
        failure: AccountReadFailure,
    ): Boolean {
        if (!failure.isTerminalAuthorizationFailure()) return false
        val authority = captured.privateDataAuthority()
        if (currentContext()?.privateDataAuthority() != authority || boundAuthority != authority) return false

        state = AccountLibraryState.Error(failure)
        if (terminalAuthorizationReportedAuthority == authority) return true

        terminalAuthorizationReportedAuthority = authority
        libraryRequestGeneration.incrementAndGet()
        committedSnapshotGeneration.incrementAndGet()
        inFlightRequest = null
        membershipInFlightSnapshotGenerations.clear()
        onTerminalAuthorizationFailure(captured, failure)
        return true
    }

    private fun matchesSnapshot(context: AuthenticatedRequestContext, snapshot: AccountLibrarySnapshot): Boolean =
        snapshot.accountIdentity == context.accountIdentity && snapshot.sessionGeneration == context.sessionGeneration

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            onTerminalAuthorizationFailure: (AuthenticatedRequestContext, AccountReadFailure) -> Unit = { _, _ -> },
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(AccountLibraryStateOwner::class.java))
                return AccountLibraryStateOwner(
                    currentContext = currentContext,
                    onTerminalAuthorizationFailure = onTerminalAuthorizationFailure,
                ) as T
            }
        }
    }
}

private fun AccountReadFailure.isTerminalAuthorizationFailure(): Boolean =
    this is AccountReadFailure.SessionExpired || this is AccountReadFailure.RiskVerificationRequired

private fun AccountLibrarySnapshot.membershipDefinition(providerListId: String): AccountPlaylistMembership? =
    playlists.firstOrNull { it.providerListId == providerListId }
        ?: favorites?.takeIf { it.providerListId == providerListId }

private fun AccountLibrarySnapshot.containsProviderListId(providerListId: String): Boolean =
    playlists.any { it.providerListId == providerListId } || favorites?.providerListId == providerListId
