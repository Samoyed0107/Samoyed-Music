package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import org.junit.Assert.*
import org.junit.Test

class LiteSavedPublicSourcePreviewTest {
    private val title = "薛之谦必听热歌 | 与谦同行，二十一载"
    private val gid = "collection_3_42_139_0"
    private fun membership() = AccountPlaylistMembership(
        providerListId = "9001",
        canonicalPlaylist = null,
        relationship = AccountPlaylistRelationship.Saved,
        providerType = 1,
        providerListVersion = 1,
        title = title,
        description = null,
        artworkUrl = null,
        creator = AccountPlaylistCreatorIdentity("42", "酷狗音乐官方歌单", "139", gid),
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
    private fun row(
        id: Int,
        name: String = title,
        creator: String = "42",
        sourceGid: String = gid,
    ): SearchPlaylistResult {
        val canonical = "lite-public-search-specialid:$id"
        return SearchPlaylistResult(
            playlist = PlaylistSummary(
                id = canonical,
                title = name,
                songCount = 139,
                description = null,
                origin = PlaylistOrigin.RemoteCatalog,
                writeOwnership = PlaylistWriteOwnership.ReadOnly,
            ),
            creator = "酷狗音乐官方歌单",
            creatorId = creator,
            playCount = null,
            sourceGlobalId = sourceGid,
            qualifiedLiteSelection = LitePlaylistSearchSnapshot(
                canonicalId = canonical,
                nativeSpecialId = id,
                qualifiedRowKey = "search4-$id",
                operationQuery = name,
                title = name,
                description = null,
                creator = "酷狗音乐官方歌单",
                creatorId = creator,
                artworkUrl = null,
                reportedSongCount = 139,
                reportedPlayCount = null,
                sourceGlobalId = sourceGid,
                sourceBackend = KugouBackend.LITE,
            ),
        )
    }

    @Test fun exactGidSelectsActualPublicSpecialId_notSavedMembershipId() {
        val found = requireNotNull(pickLiteSavedSourceSearchRow(membership(), listOf(row(6409645))))
        assertEquals("lite-public-search-specialid:6409645", found.first.playlist.id)
        assertTrue(found.second)
        assertNotEquals("9001", found.first.playlist.id)
    }

    @Test fun absentOrDifferentGidStillAllowsClearlyUnverifiedReadOnlyCreatorMatch() {
        val candidate = requireNotNull(pickLiteSavedSourceSearchRow(
            membership().copy(creator = membership().creator?.copy(providerGid = null)),
            listOf(row(6409645)),
        ))
        assertFalse(candidate.second)
        val alternate = requireNotNull(pickLiteSavedSourceSearchRow(
            membership().copy(creator = membership().creator?.copy(providerGid = "collection_3_42_9001_0")),
            listOf(row(6409645)),
        ))
        assertFalse(alternate.second)
    }

    @Test fun ambiguousOrDifferentIdentityCannotSilentlyBecomeSourceSongs() {
        assertNull(pickLiteSavedSourceSearchRow(membership(), listOf(row(11), row(12))))
        assertNull(pickLiteSavedSourceSearchRow(membership(), listOf(row(11, "other"))))
        assertNull(pickLiteSavedSourceSearchRow(
            membership().copy(relationship = AccountPlaylistRelationship.Owned),
            listOf(row(11)),
        ))
        assertNull(pickLiteSavedSourceSearchRow(
            membership().copy(providerSource = 2, savedResourceKind = AccountSavedResourceKind.Album),
            listOf(row(11)),
        ))
        assertNull(pickLiteSavedSourceSearchRow(membership(), emptyList()))
    }

    @Test fun rawSearch4RowCanProduceEphemeralQualifiedReadSnapshot() {
        val selected = requireNotNull(
            pickLiteSavedSourceSearchRow(membership(), listOf(row(11).copy(qualifiedLiteSelection = null))),
        ).first
        val qualified = LitePlaylistSearchSnapshot.fromQualifiedClick(
            selected, qualifiedRowKey = "source-search:\${selected.playlist.id}", operationQuery = title,
        )
        assertTrue(requireNotNull(qualified).matches(selected.playlist.id))
    }
}
