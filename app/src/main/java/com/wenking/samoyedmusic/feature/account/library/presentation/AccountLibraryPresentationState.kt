package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembershipState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure

/** A headless, immutable view of the existing Account library state. */
sealed interface AccountLibraryPresentationState {
    data object Idle : AccountLibraryPresentationState
    data object Loading : AccountLibraryPresentationState
    data object Empty : AccountLibraryPresentationState
    data class Error(val failure: AccountReadFailure) : AccountLibraryPresentationState
    data object InvalidSnapshot : AccountLibraryPresentationState

    class Content internal constructor(
        val snapshot: AccountLibrarySnapshot,
        val favorites: AccountPlaylistPresentation?,
        val owned: List<AccountPlaylistPresentation>,
        val saved: List<AccountPlaylistPresentation>,
        val unknown: List<AccountPlaylistPresentation>,
        val isRefreshing: Boolean,
        val refreshFailure: AccountReadFailure?,
        private val playlistsByProviderListId: Map<String, AccountPlaylistPresentation>,
        private val membershipsByProviderListId: Map<String, AccountPlaylistMembershipPresentationState>,
    ) : AccountLibraryPresentationState {
        val accountIdentity: AccountIdentity get() = snapshot.accountIdentity
        val sessionGeneration: SessionGeneration get() = snapshot.sessionGeneration
        val totalVersion: Long get() = snapshot.totalVersion

        fun playlist(providerListId: String): AccountPlaylistPresentation? = playlistsByProviderListId[providerListId]

        /** An unknown playlist ID is missing; a known ID without a load entry is NotLoaded. */
        fun membership(providerListId: String): AccountPlaylistMembershipPresentationState? =
            if (providerListId in playlistsByProviderListId) {
                membershipsByProviderListId[providerListId] ?: AccountPlaylistMembershipPresentationState.NotLoaded
            } else {
                null
            }
    }

    companion object {
        fun from(state: AccountLibraryState): AccountLibraryPresentationState = when (state) {
            AccountLibraryState.Idle -> Idle
            AccountLibraryState.Loading -> Loading
            AccountLibraryState.Empty -> Empty
            is AccountLibraryState.Error -> Error(state.failure)
            is AccountLibraryState.Content -> fromContent(state)
        }

        private fun fromContent(state: AccountLibraryState.Content): AccountLibraryPresentationState {
            val snapshot = state.snapshot
            val sourceById = LinkedHashMap<String, AccountPlaylistMembership>()
            for (source in snapshot.playlists) {
                val previous = sourceById.putIfAbsent(source.providerListId, source)
                if (previous != null && previous != source) return InvalidSnapshot
            }
            val favoriteSource = snapshot.favorites
            if (favoriteSource != null) {
                val matching = sourceById[favoriteSource.providerListId]
                if (matching != null && matching != favoriteSource) return InvalidSnapshot
            }
            val knownIds = sourceById.keys + listOfNotNull(favoriteSource?.providerListId)
            if (state.memberships.any { (id, membershipState) ->
                    id !in knownIds ||
                        (membershipState is AccountPlaylistMembershipState.Content && membershipState.snapshot.providerListId != id)
                }
            ) return InvalidSnapshot

            val favorites = favoriteSource?.let { AccountPlaylistPresentation.from(snapshot.accountIdentity, it) }
            val owned = mutableListOf<AccountPlaylistPresentation>()
            val saved = mutableListOf<AccountPlaylistPresentation>()
            val unknown = mutableListOf<AccountPlaylistPresentation>()
            val byId = LinkedHashMap<String, AccountPlaylistPresentation>()
            for (source in sourceById.values) {
                if (source.providerListId == favoriteSource?.providerListId) continue
                val presentation = AccountPlaylistPresentation.from(snapshot.accountIdentity, source)
                byId[source.providerListId] = presentation
                if (source.systemKind == AccountPlaylistSystemKind.DefaultCollection) continue
                when (source.relationship) {
                    AccountPlaylistRelationship.Owned -> owned += presentation
                    AccountPlaylistRelationship.Saved -> saved += presentation
                    AccountPlaylistRelationship.Unknown -> unknown += presentation
                }
            }
            if (favorites != null) byId[favorites.routeRef.providerListId] = favorites
            val memberships = state.memberships.mapValues { (_, value) -> AccountPlaylistMembershipPresentationState.from(value) }
            return Content(
                snapshot,
                favorites,
                owned,
                saved,
                unknown,
                state.isRefreshing,
                state.refreshFailure,
                byId,
                memberships,
            )
        }
    }
}

sealed interface AccountPlaylistMembershipPresentationState {
    data object NotLoaded : AccountPlaylistMembershipPresentationState
    data object Loading : AccountPlaylistMembershipPresentationState
    data object Empty : AccountPlaylistMembershipPresentationState
    data class Content(val snapshot: AccountPlaylistTrackSnapshot) : AccountPlaylistMembershipPresentationState
    data class Error(val failure: AccountReadFailure) : AccountPlaylistMembershipPresentationState

    companion object {
        fun from(state: AccountPlaylistMembershipState): AccountPlaylistMembershipPresentationState = when (state) {
            AccountPlaylistMembershipState.Loading -> Loading
            AccountPlaylistMembershipState.Empty -> Empty
            is AccountPlaylistMembershipState.Content -> Content(state.snapshot)
            is AccountPlaylistMembershipState.Error -> Error(state.failure)
        }
    }
}
