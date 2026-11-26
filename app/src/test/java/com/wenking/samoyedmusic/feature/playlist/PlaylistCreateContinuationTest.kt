package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistCreateContinuationTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "user-a")

    private fun playlist(
        id: String,
        relationship: AccountPlaylistRelationship = AccountPlaylistRelationship.Owned,
        systemKind: AccountPlaylistSystemKind = AccountPlaylistSystemKind.Regular,
        type: Int? = 0,
    ): AccountPlaylistPresentation = AccountPlaylistPresentation.from(
        account,
        AccountPlaylistMembership(
            providerListId = id,
            canonicalPlaylist = null,
            relationship = relationship,
            providerType = type,
            providerListVersion = 1,
            title = "Playlist $id",
            description = null,
            artworkUrl = null,
            creator = null,
            providerPrivateFlag = 0,
            providerPublishFlag = 0,
            trackCount = 0,
            providerSort = null,
            createdAt = null,
            updatedAt = null,
            systemKind = systemKind,
            providerDefaultFlag = null,
            tags = emptyList(),
        ),
    )

    @Test
    fun exactNewPositiveOwnedRegularIdIsTheOnlySelectableTarget() {
        val created = playlist("321")
        assertEquals(
            created.routeRef.segment,
            verifiedCreatedOwnedPlaylistRoute(
                "321", setOf("9", "17"), listOf(playlist("9"), created, playlist("17")),
            ),
        )
        // A zero-target initial library must be able to select the first *verified* created ID.
        assertEquals(
            created.routeRef.segment,
            verifiedCreatedOwnedPlaylistRoute("321", emptySet(), listOf(created)),
        )
    }

    @Test
    fun noGuessingByTitleMissingIdOrExistingOrDuplicateIdentity() {
        val created = playlist("321")
        assertNull(verifiedCreatedOwnedPlaylistRoute(null, emptySet(), listOf(created)))
        assertNull(verifiedCreatedOwnedPlaylistRoute("0", emptySet(), listOf(created)))
        assertNull(verifiedCreatedOwnedPlaylistRoute("-1", emptySet(), listOf(created)))
        assertNull(verifiedCreatedOwnedPlaylistRoute("song-title", emptySet(), listOf(created)))
        assertNull(verifiedCreatedOwnedPlaylistRoute("321", setOf("321"), listOf(created)))
        assertNull(verifiedCreatedOwnedPlaylistRoute("321", emptySet(), emptyList()))
        assertNull(verifiedCreatedOwnedPlaylistRoute("321", emptySet(), listOf(created, created)))
    }

    @Test
    fun savedSystemOrNonStandardOwnedRowsNeverAuthorizeSelection() {
        assertNull(verifiedCreatedOwnedPlaylistRoute(
            "321", emptySet(), listOf(playlist("321", AccountPlaylistRelationship.Saved)),
        ))
        assertNull(verifiedCreatedOwnedPlaylistRoute(
            "321", emptySet(), listOf(playlist("321", systemKind = AccountPlaylistSystemKind.Favorites)),
        ))
        assertNull(verifiedCreatedOwnedPlaylistRoute(
            "321", emptySet(), listOf(playlist("321", type = 1)),
        ))
    }
}
