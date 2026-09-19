package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.MyMusicSummaryProjection
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
        assertEquals(
            listOf("One Last Time"),
            searched.displayedEntries(FakeRecentPlaybackData.songEntries).map { it.song.title },
        )
        assertTrue(searched.search.isActive)

        assertEquals(
            listOf("source_order", "song_name", "artist_name"),
            recentSongSortOptions.map { it.id },
        )
        val sorted = RecentSongsCollectionState().selectSort("artist_name")
            .sortedEntries(FakeRecentPlaybackData.songEntries)
        assertEquals(
            sorted.map { it.song.artist }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.map { it.song.artist },
        )

        val selected = RecentSongsCollectionState().enterSelection()
            .toggleSelection(FakeRecentPlaybackData.songEntries.first().historyEntryId)
        assertEquals(1, selected.selection.selectedCount)
        assertEquals(CollectionSelectionActionId.RemoveRecent, recentStage1SelectionPolicy(false).actions.last().id)
    }

    @Test
    fun confirmedRemovalMutatesOnlyTheRootHistoryOwner() {
        val original = FakeRecentPlaybackData.songEntries
        val history = Stage1RecentPlaybackHistoryState(original)
        val targetId = original[2].historyEntryId
        val pending = RecentSongsCollectionState()
            .enterSelection()
            .toggleSelection(targetId)
            .requestRemoval()

        assertEquals(1, history.removeHistoryEntries(pending.pendingRemovalIds))
        val confirmed = pending.completeRemoval()
        assertEquals(original.filterNot { it.historyEntryId == targetId }, history.entries)
        assertTrue(confirmed.selection.selectedIds.isEmpty())
        assertEquals(original, FakeRecentPlaybackData.songEntries)
    }

    @Test
    fun rootRecentRemovalImmediatelyReprojectsMyCountAndRetainsAuthoritativeDataset() {
        val history = defaultStage1RecentPlaybackHistoryState()
        fun myProjection() = MyMusicSummaryProjection(
            favoriteSongCount = 0,
            recentSongCount = history.entries.size,
            localTrackCount = 0,
            cloudUploadedCount = 0,
        )
        val initialProjection = myProjection()
        val removed = history.entries.first()

        assertEquals(history.entries.size, initialProjection.recentSongCount)
        assertEquals(1, history.removeHistoryEntries(listOf(removed.historyEntryId)))
        val updatedProjection = myProjection()

        assertEquals(initialProjection.recentSongCount - 1, history.entries.size)
        assertEquals(history.entries.size, updatedProjection.recentSongCount)
        assertFalse(history.entries.any { it.historyEntryId == removed.historyEntryId })
        assertEquals(
            "本设备 · ${history.entries.size}首",
            updatedProjection.entries.single { it.source.name == "DevicePlaybackHistory" }.countLabel,
        )
    }

    @Test
    fun navigationOwnsExactlyOneRecentHistoryMembershipSource() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertFalse(nav.contains("recentSongCount = FakeRecentPlaybackData.songEntries.size"))
        assertEquals(
            1,
            Regex("val recentHistory = remember \\{ defaultStage1RecentPlaybackHistoryState\\(\\) }")
                .findAll(nav).count(),
        )
        assertTrue(nav.contains("recentSongCount = recentHistory.entries.size"))
        assertTrue(nav.contains("entries = recentHistory.entries"))
        assertTrue(nav.contains("onRemoveHistoryEntries = recentHistory::removeHistoryEntries"))
    }

    @Test
    fun browseCollectionsUseStableEntityIdsAndNoSecondPlaylistRoute() {
        assertEquals(FakeRecentPlaybackData.playlistEntries.size, FakeRecentPlaybackData.playlistCount)
        assertEquals(FakeRecentPlaybackData.albumEntries.size, FakeRecentPlaybackData.albumCount)
        assertEquals(FakeRecentPlaybackData.videoEntries.size, FakeRecentPlaybackData.videoCount)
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
    fun stage1DownloadEnablementUsesRootMissingSongPlanAndKeepsSharedPlaylistWrites() {
        val library = Stage1DownloadLibraryState(emptyList())
        val selected = FakeRecentPlaybackData.songEntries.take(2).map(RecentSongEntry::song)
        assertTrue(
            recentStage1SelectionPolicy(library.planDownloads(selected).selectedCount > 0).actions
                .first { it.id == CollectionSelectionActionId.Download }
                .available,
        )
        assertTrue(
            recentStage1SelectionPolicy(true).actions
                .first { it.id == CollectionSelectionActionId.AddTo }
                .available,
        )

        library.completeDownloads(selected)
        assertTrue(
            recentStage1SelectionPolicy(library.planDownloads(selected).selectedCount > 0).actions
                .first { it.id == CollectionSelectionActionId.Download }
                .available,
        )
        assertTrue(library.planDownloads(selected).isAllDownloaded)
    }

    @Test
    fun selectionDownloadAddsOnlyMissingWithoutChangingHistoryOrPlayback() {
        val sourceBefore = FakeRecentPlaybackData.songEntries.toList()
        val selected = sourceBefore.take(3).mapIndexed { index, entry ->
            entry.song.copy(
                id = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    "recent-download-$index",
                ).canonicalId(),
            )
        }
        val library = Stage1DownloadLibraryState(emptyList())
        library.completeDownload(selected.first())
        val player = FakePlayerController(selected, initialQueueIndex = 1, initiallyPlaying = true)
        val playbackBefore = player.state

        val plan = library.planDownloads(selected)
        assertEquals(selected.drop(1).map { it.id }, plan.eligibleMissingSongs.map { it.id })
        assertEquals(setOf(selected.first().id), library.managedSongIds)
        assertEquals(2, library.confirmDownloads(plan))
        assertEquals(selected.mapTo(linkedSetOf()) { it.id }, library.managedSongIds)
        assertEquals(sourceBefore, FakeRecentPlaybackData.songEntries)
        assertEquals(playbackBefore, player.state)
    }
}
