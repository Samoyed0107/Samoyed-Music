package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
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
    fun recentToolbarScrollsWithSongsAndOnlyOpaqueTableHeaderSticks() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/recent/RecentPlaybackScreen.kt").readText()
        assertTrue(source.contains("item(\"recent-song-controls\")"))
        assertTrue(source.contains("stickyHeader(\"recent-table-header\")"))
        assertFalse(source.contains("stickyHeader(\"recent-song-controls\")"))
        assertTrue(source.contains("modifier = Modifier.fillMaxWidth().background(KcpTheme.colors.background)"))
    }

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
        val repository = AtomicFilePlaybackHistoryRepository(RecentClosureMemoryStateFile())
        val owner = RecentPlaybackStateOwner(repository)
        val songs = listOf("one", "two", "three").map(::productionHistorySong)
        songs.forEach { repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(it)) }
        val targetId = songs[1].key
        val pending = RecentSongsCollectionState()
            .enterSelection()
            .toggleSelection(targetId)
            .requestRemoval()

        val result = owner.removeSongs(pending.pendingRemovalIds) as PlaybackHistoryWriteResult.Applied
        val confirmed = pending.completeRemoval()
        assertEquals(1, result.removedCount)
        assertFalse(owner.projection.songs.any { it.key == targetId })
        assertEquals(2, owner.recentSongCount)
        assertTrue(confirmed.selection.selectedIds.isEmpty())
        owner.close()
    }

    @Test
    fun rootRecentRemovalImmediatelyReprojectsMyCountAndRetainsAuthoritativeDataset() {
        val repository = AtomicFilePlaybackHistoryRepository(RecentClosureMemoryStateFile())
        val owner = RecentPlaybackStateOwner(repository)
        listOf("alpha", "beta", "gamma").map(::productionHistorySong).forEach {
            repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(it))
        }
        fun myProjection() = MyMusicSummaryProjection(
            favoriteSongCount = 0,
            recentSongCount = owner.recentSongCount,
            localTrackCount = 0,
            cloudUploadedCount = 0,
        )
        val initialProjection = myProjection()
        val removed = owner.projection.songs.first()

        assertEquals(owner.recentSongCount, initialProjection.recentSongCount)
        assertEquals(1, (owner.removeSongs(listOf(removed.key)) as PlaybackHistoryWriteResult.Applied).removedCount)
        val updatedProjection = myProjection()

        assertEquals(initialProjection.recentSongCount - 1, owner.recentSongCount)
        assertEquals(owner.recentSongCount, updatedProjection.recentSongCount)
        assertFalse(owner.projection.songs.any { it.key == removed.key })
        assertEquals(
            "本设备 · ${owner.recentSongCount}首",
            updatedProjection.entries.single { it.source.name == "DevicePlaybackHistory" }.countLabel,
        )
        owner.close()
    }

    @Test
    fun navigationOwnsExactlyOneRecentHistoryMembershipSource() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/recent/RecentPlaybackScreen.kt").readText()
        val browse = File("src/main/java/com/wenking/samoyedmusic/feature/recent/RecentBrowseContent.kt").readText()
        val recorder = File("src/main/java/com/wenking/samoyedmusic/feature/recent/RecentPlaybackRuntimeRecorder.kt").readText()

        assertFalse(nav.contains("recentSongCount = FakeRecentPlaybackData.songEntries.size"))
        assertEquals(
            1,
            Regex("val recentPlaybackStateOwner = remember\\(context\\.applicationContext\\)")
                .findAll(nav).count(),
        )
        assertTrue(nav.contains("RecentPlaybackStateOwner(ProductionPlaybackHistoryRepositoryProvider.get(context.applicationContext))"))
        assertTrue(nav.contains("recentSongCount = recentPlaybackStateOwner.recentSongCount"))
        assertTrue(nav.contains("projection = recentProjection"))
        assertTrue(nav.contains("recentPlaybackStateOwner.removeSongs(keys)"))
        assertFalse(nav.contains("defaultStage1RecentPlaybackHistoryState"))
        assertFalse(screen.contains("FakeRecentPlaybackData"))
        assertFalse(browse.contains("FakeRecentPlaybackData"))
        assertFalse(screen.contains("FakeEntityDetailCatalog"))
        assertTrue(screen.contains("rememberProviderSongTruthForSongs("))
        assertTrue(screen.contains("recentSongRowMvEntry("))
        assertTrue(screen.contains("qualityEvidence = MetadataQualityEvidence.CatalogWithoutDefaultStandard"))
        assertFalse(screen.contains("entry.song.quality, showStandard = false"))
        listOf(
            "GlobalPlaybackQualityPreference",
            "OccurrencePlaybackQualityOverride",
            "RemotePlaybackSourceRequest",
            "resolvedPlaybackQuality",
            "requestedQuality",
        ).forEach { forbiddenQualityAuthority ->
            assertFalse(forbiddenQualityAuthority, recorder.contains(forbiddenQualityAuthority))
        }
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

    private fun productionHistorySong(nativeId: String): PlaybackHistorySong {
        val canonical = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId()
        val binding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.UnknownLegacy,
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
        )
        return PlaybackHistorySong(
            key = playbackHistoryQualifiedRemoteKey(binding),
            identityKind = PlaybackHistorySongIdentityKind.REMOTE_CATALOG,
            canonicalSongId = canonical,
            remoteAuthority = PlaybackHistoryRemoteAuthority.from(binding),
            title = nativeId,
            artist = "Samoyed",
            quality = AudioQuality.Standard,
            lastPlayedSequence = 0L,
        )
    }
}

private class RecentClosureMemoryStateFile : PlaybackHistoryStateFile {
    private var payload: String? = null

    override fun read(): String? = payload

    override fun write(payload: String) {
        this.payload = payload
    }
}
