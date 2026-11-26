package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import com.wenking.samoyedmusic.feature.playlist.RemotePlaylistRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPlaylistPresentationTest {
    private val accountA = AccountIdentity(AccountProvider.KUGOU, "account-a")
    private val accountB = AccountIdentity(AccountProvider.KUGOU, "account-b")
    private val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "catalog-9")

    @Test fun absentOrInvalidMembershipArtworkPreservesExactDetailCover() = runBlocking {
        for (raw in listOf(null, "", "not-an-image", "https://user:pass@cdn.example/a.jpg")) {
            val projected = AccountPlaylistPresentation.from(accountA,
                membership(AccountPlaylistRelationship.Saved).copy(artworkUrl = raw))
            val original = detail(canonical).copy(artworkUrl = "https://cdn.example/real.jpg")
            val result = AccountPlaylistHydrator(RemotePlaylistRepository { RemoteDataResult.Success(original) })
                .hydrate(projected) as AccountPlaylistHydrationResult.Hydrated
            assertEquals(original.artworkUrl, result.detail.artworkUrl)
            assertEquals(original.tracks, result.detail.tracks)
        }
    }

    @Test fun routeRoundTripsAccountAndOpaqueProviderId() {
        val ref = AccountPlaylistRouteRef(accountA, "file/part?x=1 #雪")
        assertTrue(ref.segment.isNotBlank())
        assertFalse('/' in ref.segment)
        assertFalse("file/part" in ref.segment)
        assertEquals(ref, AccountPlaylistRouteRef.parse(ref.segment))
        val route = AppDestination.PlaylistDetail.routeFor(ref.segment)
        assertEquals(ref, AccountPlaylistRouteRef.parse(AppDestination.PlaylistDetail.playlistIdFromRoute(route)))
    }

    @Test fun sameProviderListIdBelongingToDifferentAccountsHasDistinctRoutes() {
        assertFalse(AccountPlaylistRouteRef(accountA, "shared").segment == AccountPlaylistRouteRef(accountB, "shared").segment)
    }

    @Test fun base64UrlUnderscoreInsideOpaqueIdStillRoundTrips() {
        val ref = AccountPlaylistRouteRef(accountA, "\u087f")
        assertEquals(ref, AccountPlaylistRouteRef.parse(ref.segment))
    }

    @Test fun malformedAccountRouteSegmentsFailClosed() {
        val valid = AccountPlaylistRouteRef(accountA, "shared").segment
        listOf("", "account_playlist_", "account_playlist_bad", "$valid/extra", "${valid}x", "account_playlist_!_YQ_Yg").forEach {
            assertNull(AccountPlaylistRouteRef.parse(it))
        }
    }

    @Test fun projectionRetainsMembershipAndDistinctIdentities() {
        val membership = membership(AccountPlaylistRelationship.Owned)
        val projected = AccountPlaylistPresentation.from(accountA, membership)
        assertSame(membership, projected.membership)
        assertEquals("provider-list/7", projected.routeRef.providerListId)
        assertEquals(canonical, projected.membership.canonicalPlaylist)
        assertEquals(projected.routeRef.segment, projected.summary.id)
        assertFalse(projected.summary.id == membership.providerListId)
        assertFalse(projected.summary.id == canonical.canonicalId())
        assertEquals(PlaylistOrigin.PersonalLibrary, projected.summary.origin)
        assertEquals(PlaylistWriteOwnership.OwnedWritable, projected.summary.writeOwnership)
        assertEquals("Account title", projected.summary.title)
        assertEquals("Account description", projected.summary.description)
        assertEquals(8, projected.summary.songCount)
        assertEquals("https://account/art", projected.artworkUrl)
        assertEquals(projected.artworkUrl, projected.summary.artworkUrl)
        assertEquals("Creator", projected.creator?.displayName)
        assertEquals(AccountPlaylistSystemKind.Favorites, projected.membership.systemKind)
    }

    @Test fun savedAndUnknownDoNotBecomeWritableFromCanonicalPresence() {
        assertEquals(PlaylistWriteOwnership.ReadOnly, AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Saved)).summary.writeOwnership)
        assertEquals(PlaylistWriteOwnership.Unknown, AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Unknown)).summary.writeOwnership)
    }

    @Test fun matchingCanonicalHydrationPreservesRealTracksAndAccountAuthority() = runBlocking {
        val original = detail(canonical)
        val projected = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Owned))
        val result = AccountPlaylistHydrator(RemotePlaylistRepository { requested ->
            assertEquals(canonical.canonicalId(), requested)
            RemoteDataResult.Success(original)
        }).hydrate(projected)
        assertTrue(result is AccountPlaylistHydrationResult.Hydrated)
        val hydrated = (result as AccountPlaylistHydrationResult.Hydrated).detail
        assertSame(original.tracks, hydrated.tracks)
        assertEquals(canonical.canonicalId(), hydrated.id)
        assertEquals("Account title", hydrated.title)
        assertEquals("Account description", hydrated.description)
        assertEquals("https://account/art", hydrated.artworkUrl)
        assertEquals(PlaylistWriteOwnership.OwnedWritable, hydrated.playlist.writeOwnership)
        assertEquals("provider-list/7", result.presentation.membership.providerListId)
    }

    @Test fun mismatchedCanonicalDetailIsRejected() = runBlocking {
        val projected = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Owned))
        val wrong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "other")
        val result = AccountPlaylistHydrator(RemotePlaylistRepository { RemoteDataResult.Success(detail(wrong)) }).hydrate(projected)
        assertEquals(AccountPlaylistHydrationResult.IdentityMismatch, result)
    }

    @Test fun canonicalNullIsExplicitAndNeverCallsRepository() = runBlocking {
        val projected = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Owned).copy(canonicalPlaylist = null))
        val result = AccountPlaylistHydrator(RemotePlaylistRepository { error("Repository must not be called") }).hydrate(projected)
        assertEquals(AccountPlaylistHydrationResult.NotHydratableFromCanonicalPlaylist, result)
    }

    @Test fun providerFailureRemainsNonContent() = runBlocking {
        val projected = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Saved))
        val error = RemoteDataError.ProviderFailure(403, "private playlist")
        val result = AccountPlaylistHydrator(RemotePlaylistRepository { RemoteDataResult.Failure(error) }).hydrate(projected)
        assertEquals(AccountPlaylistHydrationResult.Failure(error), result)
    }

    @Test fun onlyHydratedCanonicalDetailProducesPlaylistPlaybackContext() = runBlocking {
        val providerOnly = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Owned).copy(canonicalPlaylist = null))
        val notHydrated = AccountPlaylistHydrator(RemotePlaylistRepository { error("Repository must not be called") }).hydrate(providerOnly)
        assertNull(notHydrated.playbackCollectionContextOrNull())

        val canonicalPresentation = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Saved))
        val hydrated = AccountPlaylistHydrator(RemotePlaylistRepository { RemoteDataResult.Success(detail(canonical)) }).hydrate(canonicalPresentation)
        assertEquals(canonical, hydrated.playbackCollectionContextOrNull()?.playlist?.playlistRef)
    }

    @Test fun mismatchedHydratedDetailCannotProduceCanonicalPlaybackContext() {
        val projected = AccountPlaylistPresentation.from(accountA, membership(AccountPlaylistRelationship.Owned))
        val wrong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "other")
        val invalid = AccountPlaylistHydrationResult.Hydrated(projected, detail(wrong))
        assertNull(invalid.playbackCollectionContextOrNull())
    }

    @Test fun trackPresentationRetainsProviderFileIdBesideRealSong() {
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-7")
        val membership = AccountPlaylistTrackMembership(songRef, "provider-file/7", 4.25, 5L, 0)
        val song = song(songRef)
        val projected = AccountPlaylistTrackPresentation(membership, song)
        assertSame(membership, projected.membership)
        assertSame(song, projected.song)
        assertEquals("provider-file/7", projected.membership.providerFileId)
        assertEquals(4.25, requireNotNull(projected.membership.providerFsort), 0.0)
    }

    @Test fun unresolvedTrackPresentationRetainsMembershipOccurrenceWithoutFabricatingSong() {
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-8")
        val membership = AccountPlaylistTrackMembership(songRef, "provider-file/8", 9.5, null, 3)
        val projected = AccountPlaylistTrackPresentation(membership, null)
        assertSame(membership, projected.membership)
        assertNull(projected.song)
    }

    private fun membership(relationship: AccountPlaylistRelationship) = AccountPlaylistMembership(
        providerListId = "provider-list/7",
        canonicalPlaylist = canonical,
        relationship = relationship,
        providerType = 0,
        providerListVersion = 17,
        title = "Account title",
        description = "Account description",
        artworkUrl = "https://account/art",
        creator = AccountPlaylistCreatorIdentity("creator-1", "Creator", null, null),
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = 8,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Favorites,
        providerDefaultFlag = null,
        tags = listOf("Account tag"),
    )

    private fun detail(ref: RemoteCatalogRef): PlaylistDetail = PlaylistDetail(
        playlist = PlaylistSummary(ref.canonicalId(), "Remote title", 1, "Remote description", PlaylistOrigin.RemoteCatalog, PlaylistWriteOwnership.ReadOnly),
        creator = "Remote creator",
        description = "Remote description",
        tags = listOf("Remote tag"),
        tracks = listOf(song(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-7"))),
        downloadCapabilities = emptyList(),
        artworkUrl = "https://remote/art",
    )

    private fun song(ref: RemoteCatalogRef) = Song(ref.canonicalId(), "hash", "Real title", "Real artist", "Real album", null, 123L, AudioQuality.Standard, PlaybackAccess.Free)
}
