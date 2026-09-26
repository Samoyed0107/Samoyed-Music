package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembershipState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AccountLibraryPresentationStateTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "native-user")
    private val generation = SessionGeneration(17)

    @Test fun nonContentStatesKeepTheirExactTruth() {
        assertSame(AccountLibraryPresentationState.Idle, AccountLibraryPresentationState.from(AccountLibraryState.Idle))
        assertSame(AccountLibraryPresentationState.Loading, AccountLibraryPresentationState.from(AccountLibraryState.Loading))
        assertSame(AccountLibraryPresentationState.Empty, AccountLibraryPresentationState.from(AccountLibraryState.Empty))
        val failure = AccountReadFailure.ProviderFailure(403, "private")
        val error = AccountLibraryPresentationState.from(AccountLibraryState.Error(failure))
        assertSame(failure, (error as AccountLibraryPresentationState.Error).failure)
    }

    @Test fun contentBindsSnapshotAndPartitionsInProviderOrderWithoutRepeatingFavorites() {
        val ownedFirst = playlist("owned-2", AccountPlaylistRelationship.Owned)
        val saved = playlist("saved-1", AccountPlaylistRelationship.Saved)
        val favorite = playlist("favorite-1", AccountPlaylistRelationship.Owned, AccountPlaylistSystemKind.Favorites, null)
        val unknown = playlist("unknown-1", AccountPlaylistRelationship.Unknown)
        val ownedLast = playlist("owned-1", AccountPlaylistRelationship.Owned)
        val source = snapshot(listOf(ownedFirst, saved, favorite, unknown, ownedLast), favorite)

        val content = AccountLibraryPresentationState.from(AccountLibraryState.Content(source)) as AccountLibraryPresentationState.Content

        assertSame(account, content.accountIdentity)
        assertEquals(generation, content.sessionGeneration)
        assertEquals(42L, content.totalVersion)
        assertSame(favorite, content.favorites?.membership)
        assertNull(content.favorites?.membership?.trackCount)
        assertEquals(listOf("owned-2", "owned-1"), content.owned.map { it.routeRef.providerListId })
        assertEquals(listOf("saved-1"), content.saved.map { it.routeRef.providerListId })
        assertEquals(listOf("unknown-1"), content.unknown.map { it.routeRef.providerListId })
        assertEquals("owned-2", content.playlist("owned-2")?.membership?.providerListId)
        assertSame(favorite, content.playlist("favorite-1")?.membership)
        assertNull(content.playlist("missing"))
        assertNull(content.playlist("canonical-owned-2"))
        assertEquals(account, content.playlist("owned-2")?.routeRef?.accountIdentity)
        assertEquals("owned-2", content.playlist("owned-2")?.routeRef?.providerListId)
        val route = content.playlist("owned-2")!!.routeRef
        assertEquals(AccountPlaylistRouteRef(account, "owned-2"), AccountPlaylistRouteRef.parse(route.segment))
        val nextGeneration = AccountLibraryPresentationState.from(
            AccountLibraryState.Content(source.copy(sessionGeneration = SessionGeneration(18))),
        ) as AccountLibraryPresentationState.Content
        assertEquals(route, nextGeneration.playlist("owned-2")?.routeRef)
    }

    @Test fun favoritesCanBeSeparateFromOrdinaryPlaylistRows() {
        val favorite = playlist("favorite-1", AccountPlaylistRelationship.Unknown, AccountPlaylistSystemKind.Favorites, null)
        val content = AccountLibraryPresentationState.from(AccountLibraryState.Content(snapshot(listOf(playlist("owned-1", AccountPlaylistRelationship.Owned)), favorite))) as AccountLibraryPresentationState.Content
        assertSame(favorite, content.favorites?.membership)
        assertSame(favorite, content.playlist("favorite-1")?.membership)
        assertEquals(listOf("owned-1"), content.owned.map { it.routeRef.providerListId })
    }

    @Test fun membershipProjectionKeepsAbsenceDistinctAndPreservesSnapshotsAndFailures() {
        val track = AccountPlaylistTrackMembership(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-1"),
            "file-1", 9.0, 10L, 0,
        )
        val tracks = AccountPlaylistTrackSnapshot("owned-1", 7, 2, 1, listOf(track), "Provider name")
        val failure = AccountReadFailure.ProviderFailure(429, "try later")
        val base = snapshot(listOf(playlist("owned-1", AccountPlaylistRelationship.Owned)))

        fun project(state: AccountPlaylistMembershipState?): AccountPlaylistMembershipPresentationState {
            val memberships = if (state == null) emptyMap() else mapOf("owned-1" to state)
            val content = AccountLibraryPresentationState.from(AccountLibraryState.Content(base, memberships)) as AccountLibraryPresentationState.Content
            return requireNotNull(content.membership("owned-1"))
        }

        assertSame(AccountPlaylistMembershipPresentationState.NotLoaded, project(null))
        assertSame(AccountPlaylistMembershipPresentationState.Loading, project(AccountPlaylistMembershipState.Loading))
        assertSame(AccountPlaylistMembershipPresentationState.Empty, project(AccountPlaylistMembershipState.Empty))
        assertSame(tracks, (project(AccountPlaylistMembershipState.Content(tracks)) as AccountPlaylistMembershipPresentationState.Content).snapshot)
        assertSame(failure, (project(AccountPlaylistMembershipState.Error(failure)) as AccountPlaylistMembershipPresentationState.Error).failure)
        val content = AccountLibraryPresentationState.from(AccountLibraryState.Content(base)) as AccountLibraryPresentationState.Content
        assertNull(content.membership("missing"))
    }

    @Test fun inconsistentProviderListIdentityFailsClosed() {
        val favorite = playlist("same-id", AccountPlaylistRelationship.Owned, AccountPlaylistSystemKind.Favorites)
        val conflicting = favorite.copy(title = "different")
        assertSame(AccountLibraryPresentationState.InvalidSnapshot,
            AccountLibraryPresentationState.from(AccountLibraryState.Content(snapshot(listOf(conflicting), favorite))))
        assertSame(AccountLibraryPresentationState.InvalidSnapshot,
            AccountLibraryPresentationState.from(AccountLibraryState.Content(snapshot(listOf(conflicting, favorite)))))
        val tracks = AccountPlaylistTrackSnapshot("other-id", 0, 0, 0, emptyList())
        assertSame(AccountLibraryPresentationState.InvalidSnapshot,
            AccountLibraryPresentationState.from(AccountLibraryState.Content(snapshot(listOf(playlist("owned-1", AccountPlaylistRelationship.Owned))), mapOf("owned-1" to AccountPlaylistMembershipState.Content(tracks)))))
    }

    private fun snapshot(
        playlists: List<AccountPlaylistMembership>,
        favorites: AccountPlaylistMembership? = null,
    ) = AccountLibrarySnapshot(account, generation, 42L, playlists, favorites)

    private fun playlist(
        id: String,
        relationship: AccountPlaylistRelationship,
        kind: AccountPlaylistSystemKind = AccountPlaylistSystemKind.Regular,
        count: Int? = 8,
    ) = AccountPlaylistMembership(
        providerListId = id,
        canonicalPlaylist = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "canonical-$id"),
        relationship = relationship,
        providerType = null,
        providerListVersion = 17,
        title = id,
        description = null,
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = count,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = kind,
        providerDefaultFlag = null,
        tags = emptyList(),
    )
}
