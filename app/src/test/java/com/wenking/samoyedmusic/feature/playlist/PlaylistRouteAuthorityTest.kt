package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistRouteRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistRouteAuthorityTest {
    private val accountA = AccountIdentity(AccountProvider.KUGOU, "account-a")
    private val accountB = AccountIdentity(AccountProvider.KUGOU, "account-b")

    @Test fun accountRouteResolvesOnlyMatchingAccountMembership() {
        val ref = AccountPlaylistRouteRef(accountA, "provider/7")
        val source = resolvePlaylistRouteAuthority(ref.segment, defaultStage1PlaylistLibraryState(), snapshot(accountA))
        assertTrue(source is PlaylistRouteAuthority.Account)
        assertEquals("provider/7", (source as PlaylistRouteAuthority.Account).presentation.membership.providerListId)
        assertEquals(accountA, source.presentation.routeRef.accountIdentity)
    }

    @Test fun staleAccountRouteCannotResolveOtherAccountState() {
        val ref = AccountPlaylistRouteRef(accountA, "provider/7")
        assertEquals(PlaylistRouteAuthority.Missing, resolvePlaylistRouteAuthority(ref.segment, defaultStage1PlaylistLibraryState(), snapshot(accountB)))
        assertEquals(PlaylistRouteAuthority.Missing, resolvePlaylistRouteAuthority(ref.segment, defaultStage1PlaylistLibraryState(), null))
    }

    @Test fun sameAccountRouteSurvivesReauthenticationGenerationChange() {
        val ref = AccountPlaylistRouteRef(accountA, "provider/7")
        val laterSnapshot = snapshot(accountA).copy(sessionGeneration = SessionGeneration(99))
        assertTrue(resolvePlaylistRouteAuthority(ref.segment, defaultStage1PlaylistLibraryState(), laterSnapshot) is PlaylistRouteAuthority.Account)
    }

    @Test fun providerIdMatchingFakePlaylistStillResolvesAsAccountWithoutFakeDetail() {
        val fakeId = FakePlaylistCatalog.personalPlaylists.first().id
        val snapshot = snapshot(accountA).copy(playlists = listOf(snapshot(accountA).playlists.single().copy(providerListId = fakeId)))
        val source = resolvePlaylistRouteAuthority(AccountPlaylistRouteRef(accountA, fakeId).segment, defaultStage1PlaylistLibraryState(), snapshot)
        assertTrue(source is PlaylistRouteAuthority.Account)
        assertEquals(null, (source as PlaylistRouteAuthority.Account).presentation.membership.canonicalPlaylist)
    }

    @Test fun malformedAccountRouteCannotFallThroughToStage1OrRemote() {
        assertEquals(PlaylistRouteAuthority.Missing, resolvePlaylistRouteAuthority("account_playlist_v1_bad", defaultStage1PlaylistLibraryState(), snapshot(accountA)))
    }

    @Test fun canonicalRemoteIsSeparateFromHistoricalStage1AndInvalidRoutes() {
        val library = defaultStage1PlaylistLibraryState()
        val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "catalog-9")
        assertEquals(PlaylistRouteAuthority.CanonicalRemote(canonical), resolvePlaylistRouteAuthority(canonical.canonicalId(), library, null))
        assertEquals(PlaylistRouteAuthority.HistoricalStage1(library.ownedPlaylists.first().id), resolvePlaylistRouteAuthority(library.ownedPlaylists.first().id, library, null))
        val fakeId = FakePlaylistCatalog.discoverRecommendations.first().id
        assertEquals(PlaylistRouteAuthority.HistoricalStage1(fakeId), resolvePlaylistRouteAuthority(fakeId, library, null))
        assertEquals(PlaylistRouteAuthority.Missing, resolvePlaylistRouteAuthority("remote_kugou_playlist_!", library, null))
        assertEquals(PlaylistRouteAuthority.Missing, resolvePlaylistRouteAuthority("missing", library, null))
    }

    private fun snapshot(identity: AccountIdentity) = AccountLibrarySnapshot(
        accountIdentity = identity,
        sessionGeneration = SessionGeneration(5),
        totalVersion = 1,
        playlists = listOf(AccountPlaylistMembership(
            providerListId = "provider/7",
            canonicalPlaylist = null,
            relationship = AccountPlaylistRelationship.Owned,
            providerType = null,
            providerListVersion = null,
            title = "Account playlist",
            description = null,
            artworkUrl = null,
            creator = null,
            providerPrivateFlag = null,
            providerPublishFlag = null,
            trackCount = null,
            providerSort = null,
            createdAt = null,
            updatedAt = null,
            systemKind = AccountPlaylistSystemKind.Regular,
            providerDefaultFlag = null,
            tags = emptyList(),
        )),
        favorites = null,
    )
}
