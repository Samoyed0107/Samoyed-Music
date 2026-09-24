package com.wenking.samoyedmusic.feature.account.library

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository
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
) : ViewModel() {
    private val libraryRequestGeneration = AtomicLong(0L)
    private val committedSnapshotGeneration = AtomicLong(0L)
    private val membershipRequestGenerations = ConcurrentHashMap<String, AtomicLong>()

    var state: AccountLibraryState by mutableStateOf(AccountLibraryState.Idle)
        private set

    fun load(context: AuthenticatedRequestContext) {
        val requestGeneration = libraryRequestGeneration.incrementAndGet()
        committedSnapshotGeneration.incrementAndGet()
        state = AccountLibraryState.Loading
        (requestScope ?: viewModelScope).launch {
            val result = repository.readPlaylists(context)
            if (libraryRequestGeneration.get() != requestGeneration || !isCurrent(context)) return@launch
            if (result is AccountReadResult.Failure && result.failure == AccountReadFailure.StaleSession) return@launch
            committedSnapshotGeneration.incrementAndGet()
            state = when (result) {
                is AccountReadResult.Failure -> AccountLibraryState.Error(result.failure)
                is AccountReadResult.Success -> {
                    if (result.value.accountIdentity != context.accountIdentity ||
                        result.value.sessionGeneration != context.sessionGeneration
                    ) {
                        AccountLibraryState.Error(AccountReadFailure.InvalidResponse)
                    } else if (result.value.playlists.isEmpty()) {
                        AccountLibraryState.Empty
                    } else {
                        AccountLibraryState.Content(result.value)
                    }
                }
            }
        }
    }

    fun loadMembership(providerListId: String) {
        if (providerListId.isBlank()) return
        val content = state as? AccountLibraryState.Content ?: return
        if (content.snapshot.playlists.none { it.providerListId == providerListId }) return
        val context = currentContext() ?: return
        if (!matchesSnapshot(context, content.snapshot)) return
        val snapshotGeneration = committedSnapshotGeneration.get()

        val generation = membershipRequestGenerations
            .computeIfAbsent(providerListId) { AtomicLong(0L) }
            .incrementAndGet()
        state = content.copy(memberships = content.memberships + (providerListId to AccountPlaylistMembershipState.Loading))
        (requestScope ?: viewModelScope).launch {
            val result = repository.readPlaylistMembership(context, providerListId)
            val latestGeneration = membershipRequestGenerations[providerListId]?.get()
            if (latestGeneration != generation ||
                committedSnapshotGeneration.get() != snapshotGeneration || !isCurrent(context)
            ) return@launch
            if (result is AccountReadResult.Failure && result.failure == AccountReadFailure.StaleSession) return@launch
            val currentContent = state as? AccountLibraryState.Content ?: return@launch
            if (!matchesSnapshot(context, currentContent.snapshot)) return@launch
            if (currentContent.snapshot.playlists.none { it.providerListId == providerListId }) return@launch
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
        }
    }

    private fun isCurrent(captured: AuthenticatedRequestContext): Boolean {
        val current = currentContext() ?: return false
        return current.accountIdentity == captured.accountIdentity &&
            current.sessionGeneration == captured.sessionGeneration
    }

    private fun matchesSnapshot(context: AuthenticatedRequestContext, snapshot: AccountLibrarySnapshot): Boolean =
        snapshot.accountIdentity == context.accountIdentity && snapshot.sessionGeneration == context.sessionGeneration
}
