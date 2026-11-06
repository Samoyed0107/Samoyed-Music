package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.library.MyMusicSource
import com.wenking.samoyedmusic.feature.library.MyMusicSummaryProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AccountProductionPresentationTest {
    @Test
    fun unknownFavoritesCountStaysUnknownInsteadOfBecomingZero() {
        val summary = MyMusicSummaryProjection(
            favoriteSongCount = null,
            recentSongCount = 2,
            localTrackCount = 3,
            cloudUploadedCount = null,
        )

        assertNull(summary.favoriteSongCount)
        assertEquals("—", summary.entries.single { it.source == MyMusicSource.AccountCollection }.countLabel)
    }

    @Test
    fun providerOnlyMembershipRendersOnlyRealSongsWhilePreservingRawOccurrenceAccounting() {
        val account = AccountIdentity(AccountProvider.KUGOU, "user-a")
        val playlist = AccountPlaylistPresentation.from(account, providerPlaylist())
        val songRefA = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-a")
        val songRefBroken = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-b")
        val occurrenceA = AccountPlaylistTrackMembership(songRefA, "file-a", 1.0, 10, 0)
        val brokenOccurrence = AccountPlaylistTrackMembership(songRefBroken, "file-b", 2.0, 11, 1)
        val songA = Song(
            id = songRefA.canonicalId(),
            hash = "hash-a",
            title = "A",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 180_000,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
        )
        val snapshot = AccountPlaylistTrackSnapshot(
            providerListId = "provider-list",
            providerTotalCount = 2,
            rawRowCount = 2,
            unresolvedRowCount = 1,
            items = listOf(occurrenceA, brokenOccurrence),
            listName = "Provider only",
            presentations = listOf(
                AccountPlaylistTrackPresentation(occurrenceA, songA),
                AccountPlaylistTrackPresentation(brokenOccurrence, null),
            ),
        )

        val projection = accountPlaylistDetailProjection(playlist, snapshot)

        assertEquals(2, projection.rawOccurrenceCount)
        assertEquals(1, projection.unresolvedOccurrenceCount)
        assertEquals(listOf(songA), projection.detail.tracks)
        assertEquals(2, projection.detail.sourceTrackCount)
        assertSame(occurrenceA, projection.renderedOccurrences.single().membership)
        assertEquals("file-a", projection.renderedOccurrences.single().membership.providerFileId)
        assertNull(projection.renderedOccurrences.singleOrNull { it.song?.id == songRefBroken.canonicalId() })
    }

    @Test
    fun zeroSongSavedShellShowsTruthfulCopyStatusWithoutInventingSourceTracks() {
        val account = AccountIdentity(AccountProvider.KUGOU, "user-a")
        val member = providerPlaylist().copy(
            providerListId = "9001",
            relationship = AccountPlaylistRelationship.Saved,
            providerType = 1,
            providerSource = 1,
            savedResourceKind = com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind.Playlist,
            trackCount = 0,
            canonicalPlaylist = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "collection_3_9_9001_0",
            ),
            creator = com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity(
                "42", "Creator", "139", "collection_3_42_139_0",
            ),
        )
        val projection = accountPlaylistDetailProjection(
            AccountPlaylistPresentation.from(account, member),
            AccountPlaylistTrackSnapshot("9001", 0, 0, 0, emptyList()),
        )
        assertEquals(0, projection.detail.tracks.size)
        assertEquals(0, projection.detail.sourceTrackCount)
        assertEquals(0, projection.rawOccurrenceCount)
        org.junit.Assert.assertTrue(
            requireNotNull(projection.detail.description).contains("收藏副本实际为 0 首"),
        )
        org.junit.Assert.assertTrue(
            requireNotNull(projection.detail.description).contains("description"),
        )
    }

    private fun providerPlaylist() = AccountPlaylistMembership(
        providerListId = "provider-list",
        canonicalPlaylist = null,
        relationship = AccountPlaylistRelationship.Owned,
        providerType = 0,
        providerListVersion = 4,
        title = "Provider only",
        description = "description",
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = 2,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = null,
        tags = emptyList(),
    )
}
