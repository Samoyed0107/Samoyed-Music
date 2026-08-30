package com.kugouconcept.pad.feature.recent

import com.kugouconcept.pad.core.navigation.AppDestination
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentClosureTest {
    @Test
    fun deviceHistorySemanticsAndCategoryManagementBoundaryStayExplicit() {
        assertEquals(RecentPlaybackSource.CurrentDevicePlaybackHistory, FakeRecentPlaybackData.source)
        assertFalse(RecentPlaybackContract.supportsClearAll)
        assertFalse(RecentPlaybackContract.usesAccountListeningStatistics)
        assertEquals(
            listOf("歌曲", "歌单", "专辑", "视频"),
            RecentPlaybackCategory.entries.map(RecentPlaybackCategory::label),
        )
        assertTrue(RecentPlaybackCategory.Songs.exposesSongManagement)
        assertTrue(
            RecentPlaybackCategory.entries
                .filterNot { it == RecentPlaybackCategory.Songs }
                .none(RecentPlaybackCategory::exposesSongManagement),
        )
    }

    @Test
    fun songsSearchSortAndSelectionUseTask20Primitives() {
        val searched = RecentSongsCollectionState()
            .activateSearch()
            .updateSearchQuery("ariana")
        assertEquals(listOf("One Last Time"), searched.displayedEntries.map { it.song.title })
        assertTrue(searched.search.isActive)

        assertEquals(
            listOf("recent_order", "song_name", "artist_name"),
            recentSongSortOptions.map { it.id },
        )
        val sorted = RecentSongsCollectionState().selectSort("artist_name").sortedEntries
        assertEquals(
            sorted.map { it.song.artist }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.map { it.song.artist },
        )

        val selected = RecentSongsCollectionState().enterSelection()
            .toggleSelection(FakeRecentPlaybackData.songEntries.first().historyEntryId)
        assertEquals(1, selected.selection.selectedCount)
        assertEquals(CollectionSelectionActionId.RemoveRecent, recentStage1SelectionPolicy.actions.last().id)
    }

    @Test
    fun confirmedRemovalDeletesOnlySelectedFakeHistoryEntries() {
        val original = FakeRecentPlaybackData.songEntries
        val targetId = original[2].historyEntryId
        val pending = RecentSongsCollectionState()
            .enterSelection()
            .toggleSelection(targetId)
            .requestRemoval()

        assertEquals(original, pending.entries)
        val confirmed = pending.confirmRemoval()
        assertEquals(original.filterNot { it.historyEntryId == targetId }, confirmed.entries)
        assertTrue(confirmed.selection.selectedIds.isEmpty())
        assertEquals(original, FakeRecentPlaybackData.songEntries)
    }

    @Test
    fun browseCollectionsUseStableEntityIdsAndNoSecondPlaylistRoute() {
        assertEquals(35, FakeRecentPlaybackData.approvedPlaylistCount)
        assertEquals(4, FakeRecentPlaybackData.approvedAlbumCount)
        assertEquals(24, FakeRecentPlaybackData.approvedVideoCount)
        val playlistIds = FakeRecentPlaybackData.playlistEntries.map { it.playlist.id }
        val albumIds = FakeRecentPlaybackData.albumEntries.map(RecentAlbumEntry::id)
        val videoIds = FakeRecentPlaybackData.videoEntries.map(RecentVideoEntry::id)

        listOf(playlistIds, albumIds, videoIds).forEach { ids ->
            assertTrue(ids.all(String::isNotBlank))
            assertEquals(ids.size, ids.distinct().size)
        }
        playlistIds.forEach { playlistId ->
            val route = AppDestination.PlaylistDetail.routeFor(playlistId)
            assertTrue(route.startsWith("playlist/"))
            assertFalse(route.startsWith("recent/playlist/"))
            assertEquals(playlistId, AppDestination.PlaylistDetail.playlistIdFromRoute(route))
        }
    }

    @Test
    fun stage1KeepsDownloadDeferredAndUsesSharedPlaylistWrites() {
        assertFalse(
            recentStage1SelectionPolicy.actions
                .first { it.id == CollectionSelectionActionId.Download }
                .available,
        )
        assertTrue(
            recentStage1SelectionPolicy.actions
                .first { it.id == CollectionSelectionActionId.AddTo }
                .available,
        )
    }
}
