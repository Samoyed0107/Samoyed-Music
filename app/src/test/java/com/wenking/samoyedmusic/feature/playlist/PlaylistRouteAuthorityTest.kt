package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistRouteRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistRouteAuthorityTest {
    private val accountA = AccountIdentity(AccountProvider.KUGOU, "account-a")
    private val accountB = AccountIdentity(AccountProvider.KUGOU, "account-b")

    @Test fun myStandardSavedPublicPlaylistUsesOriginalSourceGidNotSavedShellGid() {
        val accountRoute = AccountPlaylistRouteRef(accountA, "saved-membership").segment
        val savedShell = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "saved-shell-gid")
        val publishedSource = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "published-source-gid")
        val saved = snapshot(accountA).playlists.single().copy(
            providerListId = "saved-membership",
            canonicalPlaylist = savedShell,
            creator = AccountPlaylistCreatorIdentity("provider-user", "Creator", "source-list", publishedSource.nativeId),
            relationship = AccountPlaylistRelationship.Saved,
            providerType = 1,
            providerSource = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
        )
        val root = snapshot(accountA).copy(playlists = listOf(saved))
        assertEquals(publishedSource.canonicalId(), preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root))
        assertEquals(publishedSource.canonicalId(), preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root.copy(playlists = listOf(saved.copy(canonicalPlaylist = null)))))
        assertEquals(accountRoute, preferredMyPlaylistDetailId(accountRoute, KugouBackend.LITE, root))
        assertEquals(accountRoute, preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root.copy(accountIdentity = accountB)))
        assertEquals(accountRoute, preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root.copy(playlists = listOf(saved.copy(creator = null)))))
        assertEquals(accountRoute, preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root.copy(playlists = listOf(saved.copy(creator = saved.creator?.copy(providerGid = "0"))))))
        assertEquals(accountRoute, preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root.copy(playlists = listOf(saved.copy(providerSource = 2, savedResourceKind = AccountSavedResourceKind.Album)))))
        assertEquals(accountRoute, preferredMyPlaylistDetailId(accountRoute, KugouBackend.STANDARD, root.copy(playlists = listOf(saved.copy(relationship = AccountPlaylistRelationship.Owned, providerType = 0)))))
    }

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
