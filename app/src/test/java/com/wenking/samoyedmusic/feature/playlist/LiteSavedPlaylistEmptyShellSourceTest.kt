package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import org.junit.Assert.*
import org.junit.Test

class LiteSavedPlaylistEmptyShellSourceTest {
    private val sourceGid = "collection_3_42_139_0"
    private val savedGid = "collection_3_7_9001_0"

    private fun savedShell() = AccountPlaylistMembership(
        providerListId = "9001",
        canonicalPlaylist = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, savedGid,
        ),
        relationship = AccountPlaylistRelationship.Saved,
        providerType = 1,
        providerListVersion = 7,
        title = "Official playlist",
        description = null,
        artworkUrl = null,
        creator = AccountPlaylistCreatorIdentity(
            providerUserId = "42", displayName = "Creator", providerListId = "139",
            providerGid = sourceGid,
        ),
        providerPrivateFlag = 0,
        providerPublishFlag = 1,
        trackCount = 0,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = 0,
        tags = emptyList(),
        providerSource = 1,
        savedResourceKind = AccountSavedResourceKind.Playlist,
    )

    @Test
    fun acceptedSavedShellWithZeroSongsExposesPublicSourceButPreservesActualCount() {
        val evidence = requireNotNull(liteEmptySavedPlaylistSourceOrNull(savedShell()))
        assertEquals("9001", evidence.accountMembershipListId)
        assertEquals(0, evidence.actualSavedSongCount)
        assertEquals(sourceGid, evidence.originalPublicRef.nativeId)
        assertNotEquals(savedGid, evidence.originalPublicRef.nativeId)
    }

    @Test
    fun differentResourceKindsOwnedAndNonzeroMembershipNeverFallThrough() {
        val baseline = savedShell()
        val bad = listOf(
            baseline.copy(trackCount = 139),
            baseline.copy(trackCount = null),
            baseline.copy(relationship = AccountPlaylistRelationship.Owned),
            baseline.copy(providerType = 0),
            baseline.copy(providerSource = 2, savedResourceKind = AccountSavedResourceKind.Album),
            baseline.copy(providerSource = null),
            baseline.copy(creator = null),
            baseline.copy(creator = baseline.creator?.copy(providerGid = null)),
            baseline.copy(creator = baseline.creator?.copy(providerUserId = "43")),
            baseline.copy(creator = baseline.creator?.copy(providerGid = savedGid)),
            baseline.copy(creator = baseline.creator?.copy(providerGid = "not-a-gid")),
        )
        assertTrue(bad.all { liteEmptySavedPlaylistSourceOrNull(it) == null })
    }
}
