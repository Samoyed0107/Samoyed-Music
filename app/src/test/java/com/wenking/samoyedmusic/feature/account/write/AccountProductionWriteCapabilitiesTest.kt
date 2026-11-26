package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembershipState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackProviderWriteMetadata
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistTrackPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountProductionWriteCapabilitiesTest {
    @Test
    fun confirmedUnfavoriteOverridesOldPresentSnapshotForNextCollect() {
        val stale = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata))),
        )
        val evidence = AccountWriteSong(songRef, "quality-hash", "Song 1", 210_000L, 123_456L, 320_000)
        val membership = accountSongFavoriteMembership(stale, songRef, songRef to false,
            AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded())))
        assertEquals(AccountFavoriteMembership.NotFavorite, membership)
        assertEquals(AccountFavoriteWriteAction.Favorite(evidence), accountFavoriteWriteAction(
            true, false, stale, songRef, evidence, favoriteMembership = membership,
        ))
        // Confirmation of absence cannot supply a missing current-source ADD tuple.
        assertEquals(AccountFavoriteWriteAction.Unavailable, accountFavoriteWriteAction(
            true, false, stale, songRef, evidence, currentPlaybackWriteSongEvidence = null,
            favoriteMembership = membership,
        ))
    }

    @Test
    fun confirmedFavoriteOverridesOldAbsentSnapshotForNextUncollect() {
        val stale = AccountPlaylistMembershipPresentationState.Empty
        val membership = accountSongFavoriteMembership(stale, songRef, songRef to true,
            AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded())))
        assertEquals(AccountFavoriteMembership.Favorite, membership)
        assertEquals(AccountFavoriteWriteAction.Unfavorite(songRef), accountFavoriteWriteAction(
            true, false, stale, songRef, null, currentPlaybackWriteSongEvidence = null,
            favoriteMembership = membership,
        ))
    }

    @Test
    fun sourcePreflightCompletesUsingConfirmedAbsenceWhileLibraryMembershipReloads() {
        val canonical = songRef.copy(nativeId = "32100650")
        val source = song.copy(id = canonical.canonicalId(), hash = "B3A52A7A958BF0AED0EBFBA2E9A818B7")
        val evidence = AccountWriteSong(canonical, source.hash!!, source.title, 210_000L, 123_456L, 320_000)
        val reloading = AccountPlaylistMembershipPresentationState.Loading
        val projected = accountSongFavoriteMembership(reloading, canonical, canonical to false,
            AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded())))
        assertTrue(accountFavoriteSourcePreflightAllowed(source, projected, true, false))
        assertEquals(AccountFavoriteWriteAction.Favorite(evidence), accountFavoriteWriteAction(
            true, false, reloading, canonical, evidence, favoriteMembership = projected,
        ))
        // Incomplete membership alone never proves absence.
        assertEquals(AccountFavoriteWriteAction.Unavailable, accountFavoriteWriteAction(
            true, false, reloading, canonical, evidence,
        ))
    }

    @Test
    fun rapidTapsUsePendingIntentAndCannotAdmitDuplicateOrOppositeWrite() {
        for (desired in listOf(true, false)) {
            val projected = accountSongFavoriteMembership(AccountPlaylistMembershipPresentationState.Empty,
                songRef, songRef to desired, AccountWriteState.Pending(9))
            assertEquals(if (desired) AccountFavoriteMembership.PendingFavorite else AccountFavoriteMembership.PendingUnfavorite, projected)
            assertEquals(AccountFavoriteWriteAction.Unavailable, accountFavoriteWriteAction(
                true, true, AccountPlaylistMembershipPresentationState.Empty, songRef, null,
                favoriteMembership = projected,
            ))
        }
    }

    @Test
    fun failureAmbiguityAndDifferentSongNeverPublishOptimisticSuccess() {
        val failure = AccountWritePublishedResult.Single(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure))
        val ambiguous = AccountWritePublishedResult.Single(AccountWriteOutcome.Ambiguous)
        for (state in listOf(AccountWriteState.Failed(failure), AccountWriteState.Ambiguous(ambiguous), AccountWriteState.Idle)) {
            assertEquals(AccountFavoriteMembership.NotFavorite, accountSongFavoriteMembership(
                AccountPlaylistMembershipPresentationState.Empty, songRef, songRef to true, state,
            ))
            assertNull(accountWriteSuccessMessage(state))
        }
        val other = songRef.copy(nativeId = "other-song")
        assertEquals(AccountFavoriteMembership.NotFavorite, accountSongFavoriteMembership(
            AccountPlaylistMembershipPresentationState.Empty, songRef, other to true,
            AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded())),
        ))
    }

    @Test
    fun noOpGetsAlreadyConsistentFeedbackWhileRealSuccessKeepsExistingFeedback() {
        val noOp = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.NoOpAlreadySatisfied))
        val success = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded()))
        assertEquals("账号状态已一致，无需重复操作", accountWriteSuccessMessage(noOp))
        assertEquals("账号操作已完成，正在同步最新状态", accountWriteSuccessMessage(success))
        assertEquals(AccountFavoriteMembership.NotFavorite, accountSongFavoriteMembership(
            AccountPlaylistMembershipPresentationState.Empty, songRef, songRef to false, noOp,
        ))
    }

    private val account = AccountIdentity(AccountProvider.KUGOU, "user-1")
    private val generation = SessionGeneration(7)
    private val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-1")
    private val song = Song(
        id = songRef.canonicalId(),
        hash = "quality-hash",
        title = "Song 1",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 210_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )
    private val metadata = AccountPlaylistTrackProviderWriteMetadata(
        providerHash = "quality-hash",
        timelenMs = 210_000L,
        sizeBytes = 123_456L,
        providerBitrate = 320_000,
    )

    @Test
    fun authoritativeAbsentFavoriteWithCompleteMetadataProjectsFavorite_andExistingProjectsUnfavorite() {
        val favorites = playlist("favorites", AccountPlaylistRelationship.Saved, AccountPlaylistSystemKind.Favorites)
        val owned = playlist("owned", AccountPlaylistRelationship.Owned)
        val ownedTracks = trackSnapshot("owned", listOf(trackPresentation(songRef, song, metadata)))
        val absent = content(
            playlists = listOf(favorites, owned),
            favorites = favorites,
            memberships = mapOf(
                "favorites" to AccountPlaylistMembershipState.Empty,
                "owned" to AccountPlaylistMembershipState.Content(ownedTracks),
            ),
        )
        val writeSong = accountWriteSongEvidence(absent, song.id)
        val favorite = accountFavoriteWriteAction(
            authenticated = true,
            writePending = false,
            favoritesMembership = absent.membership("favorites"),
            canonicalSong = songRef,
            writeSongEvidence = writeSong,
        )

        assertEquals(songRef, writeSong?.canonicalSong)
        assertEquals(metadata.sizeBytes, writeSong?.sizeBytes)
        assertEquals(AccountFavoriteWriteAction.Favorite(writeSong!!), favorite)

        val existingSnapshot = trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata)))
        val existing = content(
            playlists = listOf(favorites, owned),
            favorites = favorites,
            memberships = mapOf(
                "favorites" to AccountPlaylistMembershipState.Content(existingSnapshot),
                "owned" to AccountPlaylistMembershipState.Content(ownedTracks),
            ),
        )
        assertEquals(
            AccountFavoriteWriteAction.Unfavorite(songRef),
            accountFavoriteWriteAction(
                authenticated = true,
                writePending = false,
                favoritesMembership = existing.membership("favorites"),
                canonicalSong = songRef,
                writeSongEvidence = accountWriteSongEvidence(existing, song.id),
            ),
        )
    }

    @Test
    fun currentResolvedPlaybackTupleIsPrimaryFavoriteAddEvidenceBeforeMembershipFallback() {
        val favorites = playlist("favorites", AccountPlaylistRelationship.Saved, AccountPlaylistSystemKind.Favorites)
        val owned = playlist("owned", AccountPlaylistRelationship.Owned)
        val fallbackMetadata = metadata.copy(providerHash = "fallback-hash")
        val content = content(
            playlists = listOf(favorites, owned),
            favorites = favorites,
            memberships = mapOf(
                "favorites" to AccountPlaylistMembershipState.Empty,
                "owned" to AccountPlaylistMembershipState.Content(
                    trackSnapshot("owned", listOf(trackPresentation(songRef, song, fallbackMetadata))),
                ),
            ),
        )
        val resolved = accountResolvedPlaybackWriteSongEvidence(
            song = song,
            metadata = RemoteFavoriteWriteMetadata(
                providerHash = "resolved-hash",
                timelenMs = 210_000L,
                sizeBytes = 999_999L,
                providerBitrate = 128_000,
            ),
        )
        val fallback = accountWriteSongEvidence(content, song.id)

        assertEquals("resolved-hash", resolved?.providerHash)
        assertEquals(
            AccountFavoriteWriteAction.Favorite(resolved!!),
            accountFavoriteWriteAction(
                authenticated = true,
                writePending = false,
                favoritesMembership = content.membership("favorites"),
                canonicalSong = songRef,
                writeSongEvidence = fallback,
                currentPlaybackWriteSongEvidence = resolved,
            ),
        )
    }

    @Test
    fun currentResolvedPlaybackEvidenceFailsClosedWithoutCanonicalSongOrTuple() {
        assertNull(accountResolvedPlaybackWriteSongEvidence(song, metadata = null))
        assertNull(
            accountResolvedPlaybackWriteSongEvidence(
                song = song.copy(id = "local-song"),
                metadata = RemoteFavoriteWriteMetadata("resolved-hash", 210_000L, 999_999L, 128_000),
            ),
        )
        assertNull(
            accountResolvedPlaybackWriteSongEvidence(
                song = song.copy(title = "   "),
                metadata = RemoteFavoriteWriteMetadata("resolved-hash", 210_000L, 999_999L, 128_000),
            ),
        )
    }

    @Test
    fun c01CompleteCurrentTupleOverridesStaleMembershipAddEvidence() {
        val stale = AccountWriteSong(songRef, "old-h", song.title, 210_000L, 123_456L, 320_000)
        val current = AccountWriteSong(songRef, "actual-b", song.title, 210_000L, 999_999L, 128_000)

        assertEquals(
            AccountFavoriteWriteAction.Favorite(current),
            accountFavoriteWriteAction(
                true,
                false,
                AccountPlaylistMembershipPresentationState.Empty,
                songRef,
                stale,
                current,
            ),
        )
    }

    @Test
    fun c05NoApplicableCurrentPlaybackAuthorityPreservesMembershipFallback() {
        val membership = AccountWriteSong(songRef, "membership-h", song.title, 210_000L, 123_456L, 320_000)

        assertEquals(
            AccountFavoriteWriteAction.Favorite(membership),
            accountFavoriteWriteAction(
                true,
                false,
                AccountPlaylistMembershipPresentationState.Empty,
                songRef,
                membership,
            ),
        )
    }

    @Test
    fun c06UnfavoriteIgnoresIncompleteCurrentAddTupleAndUsesMembershipAuthority() {
        val present = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata))),
        )

        assertEquals(
            AccountFavoriteWriteAction.Unfavorite(songRef),
            accountFavoriteWriteAction(
                true,
                false,
                present,
                songRef,
                writeSongEvidence = null,
                currentPlaybackWriteSongEvidence = null,
            ),
        )
    }

    @Test
    fun c07ApplicableCurrentSourceWithoutTupleBlocksStaleMembershipAddFallback() {
        val stale = AccountWriteSong(songRef, "old-high-h", song.title, 210_000L, 123_456L, 320_000)

        assertEquals(
            AccountFavoriteWriteAction.Unavailable,
            accountFavoriteWriteAction(
                true,
                false,
                AccountPlaylistMembershipPresentationState.Empty,
                songRef,
                stale,
                currentPlaybackWriteSongEvidence = null,
            ),
        )
    }

    @Test
    fun favoriteRemoveIgnoresAddTupleAndPendingOrLoggedOutStillBlocksMutation() {
        val present = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata))),
        )
        val resolved = AccountWriteSong(songRef, "resolved-hash", song.title, 210_000L, 999_999L, 128_000)

        assertEquals(
            AccountFavoriteWriteAction.Unfavorite(songRef),
            accountFavoriteWriteAction(true, false, present, songRef, null, resolved),
        )
        assertEquals(
            AccountFavoriteWriteAction.Unavailable,
            accountFavoriteWriteAction(false, false, AccountPlaylistMembershipPresentationState.Empty, songRef, null, resolved),
        )
        assertEquals(
            AccountFavoriteWriteAction.Unavailable,
            accountFavoriteWriteAction(true, true, AccountPlaylistMembershipPresentationState.Empty, songRef, null, resolved),
        )
    }

    @Test
    fun unknownIncompleteOrPendingFavoriteFailsClosed() {
        val incomplete = AccountPlaylistTrackSnapshot(
            providerListId = "favorites",
            providerTotalCount = 2,
            rawRowCount = 1,
            unresolvedRowCount = 0,
            items = emptyList(),
            presentations = emptyList(),
        )
        val evidence = AccountWriteSong(songRef, "quality-hash", "Song 1", 210_000L, 123_456L, 320_000)

        listOf(
            null,
            com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState.NotLoaded,
            com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState.Loading,
            com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState.Content(incomplete),
        ).forEach { membership ->
            assertEquals(
                AccountFavoriteWriteAction.Unavailable,
                accountFavoriteWriteAction(true, false, membership, songRef, evidence),
            )
        }
        assertEquals(
            AccountFavoriteWriteAction.Unavailable,
            accountFavoriteWriteAction(
                true,
                true,
                com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState.Empty,
                songRef,
                evidence,
            ),
        )
    }

    @Test
    fun sourceFavoritePreflightOnlyAdmitsKnownAbsentAndVerifiableProviderSong() {
        val source = song.copy(
            id = songRef.copy(nativeId = "32100650").canonicalId(),
            hash = "B3A52A7A958BF0AED0EBFBA2E9A818B7",
        )
        assertTrue(accountFavoriteSourcePreflightAllowed(
            source, AccountFavoriteMembership.NotFavorite, true, false,
        ))
        listOf(AccountFavoriteMembership.Favorite, AccountFavoriteMembership.Unknown).forEach {
            assertFalse(accountFavoriteSourcePreflightAllowed(source, it, true, false))
        }
        assertFalse(accountFavoriteSourcePreflightAllowed(
            source, AccountFavoriteMembership.NotFavorite, false, false,
        ))
        assertFalse(accountFavoriteSourcePreflightAllowed(
            source, AccountFavoriteMembership.NotFavorite, true, true,
        ))
        assertFalse(accountFavoriteSourcePreflightAllowed(
            source.copy(hash = null), AccountFavoriteMembership.NotFavorite, true, false,
        ))
        assertFalse(accountFavoriteSourcePreflightAllowed(
            source.copy(id = "local:1"), AccountFavoriteMembership.NotFavorite, true, false,
        ))
    }

    @Test
    fun favoriteMembershipTruthUsesOnlyCompleteAuthoritativeMembership() {
        val present = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata))),
        )
        val absent = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(
                songRef.copy(nativeId = "other-song"),
                song.copy(id = songRef.copy(nativeId = "other-song").canonicalId()),
                metadata,
            ))),
        )
        val duplicate = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(
                trackPresentation(songRef, song, metadata),
                trackPresentation(songRef, song, metadata),
            )),
        )
        val incomplete = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata))).copy(providerTotalCount = 2),
        )

        assertEquals(AccountFavoriteMembership.Favorite, accountFavoriteMembership(present, songRef))
        assertEquals(AccountFavoriteMembership.NotFavorite, accountFavoriteMembership(absent, songRef))
        assertEquals(AccountFavoriteMembership.NotFavorite,
            accountFavoriteMembership(AccountPlaylistMembershipPresentationState.Empty, songRef))
        listOf(
            null,
            AccountPlaylistMembershipPresentationState.NotLoaded,
            AccountPlaylistMembershipPresentationState.Loading,
            AccountPlaylistMembershipPresentationState.Error(AccountReadFailure.Transport),
            incomplete,
            duplicate,
        ).forEach { membership ->
            assertEquals(AccountFavoriteMembership.Unknown, accountFavoriteMembership(membership, songRef))
        }
    }

    @Test
    fun pendingDisablesWritesWithoutChangingKnownFavoriteMembership() {
        val present = AccountPlaylistMembershipPresentationState.Content(
            trackSnapshot("favorites", listOf(trackPresentation(songRef, song, metadata))),
        )
        val absent = AccountPlaylistMembershipPresentationState.Empty
        val evidence = AccountWriteSong(songRef, "quality-hash", "Song 1", 210_000L, 123_456L, 320_000)

        assertEquals(AccountFavoriteMembership.Favorite, accountFavoriteMembership(present, songRef))
        assertEquals(AccountFavoriteWriteAction.Unavailable,
            accountFavoriteWriteAction(true, true, present, songRef, evidence))
        assertEquals(AccountFavoriteMembership.NotFavorite, accountFavoriteMembership(absent, songRef))
        assertEquals(AccountFavoriteWriteAction.Unavailable,
            accountFavoriteWriteAction(true, true, absent, songRef, evidence))
        assertEquals(AccountFavoriteMembership.Unknown,
            accountFavoriteMembership(AccountPlaylistMembershipPresentationState.Loading, songRef))
    }

    @Test
    fun addTargetsAreAuthoritativeOwnedOnly_andPendingClosesCapability() {
        val ownedA = playlist("owned-a", AccountPlaylistRelationship.Owned)
        val saved = playlist("saved", AccountPlaylistRelationship.Saved)
        val unknown = playlist("unknown", AccountPlaylistRelationship.Unknown)
        val ownedB = playlist("owned-b", AccountPlaylistRelationship.Owned)
        val content = content(listOf(ownedA, saved, unknown, ownedB))

        assertEquals(
            listOf("owned-a", "owned-b"),
            accountOwnedAddTargets(content, authenticated = true, writePending = false)
                .map { it.routeRef.providerListId },
        )
        assertTrue(accountOwnedAddTargets(content, authenticated = true, writePending = true).isEmpty())
        assertTrue(accountOwnedAddTargets(content, authenticated = false, writePending = false).isEmpty())
    }

    @Test
    fun accountRouteActionsUseAuthoritativeRelationshipOnly() {
        val owned = playlist("owned", AccountPlaylistRelationship.Owned)
        val saved = playlist("saved", AccountPlaylistRelationship.Saved)
        val unknown = playlist("unknown", AccountPlaylistRelationship.Unknown)
        val content = content(listOf(owned, saved, unknown))

        assertEquals(
            AccountRoutePlaylistWriteAction.DeleteOwned(content.playlist("owned")!!.routeRef),
            accountRoutePlaylistWriteAction(content.playlist("owned")!!, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.UnsaveSaved(saved.canonicalPlaylist!!, null),
            accountRoutePlaylistWriteAction(content.playlist("saved")!!, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.Unavailable,
            accountRoutePlaylistWriteAction(content.playlist("unknown")!!, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.Unavailable,
            accountRoutePlaylistWriteAction(content.playlist("owned")!!, authenticated = true, writePending = true),
        )
    }

    @Test
    fun liteSavedRouteCanUnsaveWithoutCanonicalPlaylistWhenRootSourceIdentityIsExact() {
        val saved = playlist("saved-lite", AccountPlaylistRelationship.Saved, canonical = null).copy(
            providerType = 1,
            providerSource = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", "Creator", "1234", null),
        )
        val content = content(listOf(saved))
        assertEquals(
            AccountRoutePlaylistWriteAction.UnsaveSaved(
                canonicalPlaylist = null,
                liteSourceIdentity = LitePlaylistSourceIdentity("99", "1234"),
            ),
            accountRoutePlaylistWriteAction(
                content.playlist("saved-lite")!!,
                authenticated = true,
                writePending = false,
            ),
        )
        val gidOnly = saved.copy(
            creator = AccountPlaylistCreatorIdentity("99", "Creator", null, "collection_0_99_1234_0"),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.UnsaveSaved(
                canonicalPlaylist = null,
                liteSourceIdentity = LitePlaylistSourceIdentity("99", "1234", "collection_0_99_1234_0"),
            ),
            accountRoutePlaylistWriteAction(
                content(listOf(gidOnly)).playlist("saved-lite")!!,
                authenticated = true,
                writePending = false,
            ),
        )
        val gidAndExplicit = saved.copy(
            creator = AccountPlaylistCreatorIdentity("99", "Creator", "1234", "collection_0_99_1234_0"),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.UnsaveSaved(
                canonicalPlaylist = null,
                liteSourceIdentity = LitePlaylistSourceIdentity("99", "1234", "collection_0_99_1234_0"),
            ),
            accountRoutePlaylistWriteAction(
                content(listOf(gidAndExplicit)).playlist("saved-lite")!!,
                authenticated = true,
                writePending = false,
            ),
        )
        val conflictingExplicitList = saved.copy(
            creator = AccountPlaylistCreatorIdentity("99", "Creator", "9999", "collection_0_99_1234_0"),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.Unavailable,
            accountRoutePlaylistWriteAction(
                content(listOf(conflictingExplicitList)).playlist("saved-lite")!!,
                authenticated = true,
                writePending = false,
            ),
        )
        val mismatchedGid = saved.copy(
            creator = AccountPlaylistCreatorIdentity("99", "Creator", "1234", "collection_0_100_1234_0"),
        )
        assertEquals(
            AccountRoutePlaylistWriteAction.Unavailable,
            accountRoutePlaylistWriteAction(
                content(listOf(mismatchedGid)).playlist("saved-lite")!!,
                authenticated = true,
                writePending = false,
            ),
        )
    }

    @Test
    fun playlistAddCanUseTrustedCurrentPlaybackTupleWithoutAccountMembership() {
        val empty = content(emptyList())
        val source = RemoteFavoriteWriteMetadata("current-source-hash", 205_000L, 456_789L, 192_000)
        val expected = requireNotNull(accountResolvedPlaybackWriteSongEvidence(song, source))
        assertEquals(
            expected,
            accountPlaylistAddWriteSongEvidence(empty, song, song, true, source),
        )
        assertNull(accountPlaylistAddWriteSongEvidence(empty, song, song, true, null))
        assertNull(accountPlaylistAddWriteSongEvidence(empty, song, song, false, source))
    }

    @Test
    fun currentPlaybackTupleTakesPrecedenceOverStaleMembershipTuple() {
        val owned = playlist("owned", AccountPlaylistRelationship.Owned)
        val stale = content(
            listOf(owned),
            memberships = mapOf("owned" to AccountPlaylistMembershipState.Content(
                trackSnapshot("owned", listOf(trackPresentation(songRef, song, metadata))),
            )),
        )
        val newSource = RemoteFavoriteWriteMetadata("current-source-hash", 206_000L, 456_789L, 192_000)
        assertEquals(
            "current-source-hash",
            accountPlaylistAddWriteSongEvidence(stale, song, song, true, newSource)?.providerHash,
        )
        assertNull(accountPlaylistAddWriteSongEvidence(stale, song, song, true, null))
        assertEquals(
            metadata.providerHash,
            accountPlaylistAddWriteSongEvidence(stale, song, song, false, newSource)?.providerHash,
        )
    }

    @Test
    fun canonicalRemoteSaveProjectionIsSaveUnsaveOrUnknownWithoutGuessing() {
        val remote = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "remote-1")
        val saved = playlist("saved", AccountPlaylistRelationship.Saved, canonical = remote)
        val unknown = playlist("unknown", AccountPlaylistRelationship.Unknown, canonical = remote)
        val savedContent = content(listOf(saved))
        val unknownContent = content(listOf(unknown))
        val emptyContent = content(emptyList())

        assertEquals(
            AccountRemotePlaylistWriteAction.Unsave(remote),
            accountRemotePlaylistWriteAction(savedContent, remote, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Save(remote),
            accountRemotePlaylistWriteAction(emptyContent, remote, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Unavailable,
            accountRemotePlaylistWriteAction(unknownContent, remote, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Unavailable,
            accountRemotePlaylistWriteAction(AccountLibraryPresentationState.Loading, remote, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Unavailable,
            accountRemotePlaylistWriteAction(savedContent, remote, authenticated = true, writePending = true),
        )
        assertNull(accountWriteSongEvidence(emptyContent, song.id))
    }

    @Test
    fun savedSourceGidTakesPrecedenceOverRelationshipCopyIdentityForRemoteActions() {
        val original = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "public-source-111")
        val copy = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "saved-copy-empty")
        val saved = playlist("saved-9009", AccountPlaylistRelationship.Saved, canonical = copy).copy(
            providerType = 1,
            providerSource = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity(null, "Creator", "source-list", original.nativeId),
        )
        val savedContent = content(listOf(saved))
        assertEquals(
            AccountRemotePlaylistWriteAction.Unsave(original),
            accountRemotePlaylistWriteAction(savedContent, original, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Save(copy),
            accountRemotePlaylistWriteAction(savedContent, copy, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Save(original),
            accountRemotePlaylistWriteAction(content(listOf(saved.copy(
                providerSource = 2,
                savedResourceKind = AccountSavedResourceKind.Album,
            ))), original, authenticated = true, writePending = false),
        )
        assertEquals(
            AccountRemotePlaylistWriteAction.Unsave(copy),
            accountRemotePlaylistWriteAction(content(listOf(saved.copy(creator = null))),
                copy, authenticated = true, writePending = false),
        )
    }

    @Test
    fun liteRemotePlaylistAction_requiresExactSourceIdentity_andDuplicatesFailClosed() {
        val canonical = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Playlist,
            "1234",
        )
        val source = LitePlaylistSourceIdentity(
            creatorUserId = "99",
            sourceListId = "1234",
        )
        val saved = playlist("9009", AccountPlaylistRelationship.Saved, canonical = canonical).copy(
            providerType = 1,
            providerSource = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", "Creator", "1234", null),
        )

        assertEquals(
            AccountLiteRemotePlaylistWriteAction.Save(canonical, source),
            accountLiteRemotePlaylistWriteAction(
                content(emptyList()),
                canonical,
                source,
                authenticated = true,
                writePending = false,
            ),
        )
        assertEquals(
            AccountLiteRemotePlaylistWriteAction.Unsave(canonical, source),
            accountLiteRemotePlaylistWriteAction(
                content(listOf(saved)),
                canonical,
                source,
                authenticated = true,
                writePending = false,
            ),
        )
        assertEquals(
            AccountLiteRemotePlaylistWriteAction.Unavailable,
            accountLiteRemotePlaylistWriteAction(
                content(listOf(saved, saved.copy(providerListId = "9010"))),
                canonical,
                source,
                authenticated = true,
                writePending = false,
            ),
        )
        assertEquals(
            AccountLiteRemotePlaylistWriteAction.Save(canonical, source),
            accountLiteRemotePlaylistWriteAction(
                content(listOf(saved.copy(
                    creator = AccountPlaylistCreatorIdentity("100", "Other", "1234", null),
                ))),
                canonical,
                source,
                authenticated = true,
                writePending = false,
            ),
        )
    }

    @Test
    fun liteSongWriteEvidence_requiresCanonicalMixSongIdAndRealHash_butAllowsZeroOptionalMediaFields() {
        val canonical = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "5566",
        )
        val liteSong = song.copy(
            id = canonical.canonicalId(),
            hash = "ABCDEF0123456789ABCDEF0123456789",
            durationMs = null,
            providerAlbumId = "77",
        )
        val evidence = requireNotNull(accountLiteWriteSongEvidence(liteSong))
        assertEquals(canonical, evidence.canonicalSong)
        assertEquals("abcdef0123456789abcdef0123456789", evidence.providerHash)
        assertEquals(0L, evidence.timelenMs)
        assertEquals(0L, evidence.sizeBytes)
        assertEquals(0, evidence.providerBitrate)
        assertEquals("77", evidence.providerAlbumId)

        assertNull(accountLiteWriteSongEvidence(liteSong.copy(hash = null)))
        assertNull(accountLiteWriteSongEvidence(liteSong.copy(hash = "not-a-provider-hash")))
        assertNull(accountLiteWriteSongEvidence(liteSong.copy(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "not-numeric",
            ).canonicalId(),
        )))
    }

    private fun content(
        playlists: List<AccountPlaylistMembership>,
        favorites: AccountPlaylistMembership? = null,
        memberships: Map<String, AccountPlaylistMembershipState> = emptyMap(),
    ): AccountLibraryPresentationState.Content = AccountLibraryPresentationState.from(
        AccountLibraryState.Content(
            snapshot = AccountLibrarySnapshot(account, generation, 42L, playlists, favorites),
            memberships = memberships,
        ),
    ) as AccountLibraryPresentationState.Content

    private fun playlist(
        id: String,
        relationship: AccountPlaylistRelationship,
        kind: AccountPlaylistSystemKind = AccountPlaylistSystemKind.Regular,
        canonical: RemoteCatalogRef? = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "canonical-$id"),
    ) = AccountPlaylistMembership(
        providerListId = id,
        canonicalPlaylist = canonical,
        relationship = relationship,
        providerType = null,
        providerListVersion = null,
        title = id,
        description = null,
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = null,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = kind,
        providerDefaultFlag = null,
        tags = emptyList(),
    )

    private fun trackPresentation(
        ref: RemoteCatalogRef,
        song: Song,
        metadata: AccountPlaylistTrackProviderWriteMetadata,
    ) = AccountPlaylistTrackPresentation(
        membership = AccountPlaylistTrackMembership(ref, "file-${ref.nativeId}", 1.0, 1L, 0),
        song = song,
        providerWriteMetadata = metadata,
    )

    private fun trackSnapshot(
        providerListId: String,
        rows: List<AccountPlaylistTrackPresentation>,
    ) = AccountPlaylistTrackSnapshot(
        providerListId = providerListId,
        providerTotalCount = rows.size,
        rawRowCount = rows.size,
        unresolvedRowCount = 0,
        items = rows.map { it.membership },
        presentations = rows,
    )
}
