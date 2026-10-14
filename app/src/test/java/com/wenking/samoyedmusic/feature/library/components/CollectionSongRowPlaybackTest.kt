package com.wenking.samoyedmusic.feature.library.components

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadSection
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.listeningrank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.listeningrank.Stage1ListeningRankData
import com.wenking.samoyedmusic.feature.listeningrank.listeningRankQueue
import com.wenking.samoyedmusic.feature.playlist.FakePlaylistDetailData
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.recent.RecentSongEntry
import com.wenking.samoyedmusic.feature.search.FakeSearchResultsData
import com.wenking.samoyedmusic.feature.search.SearchSongResult
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSongRowPlaybackTest {
    @Test
    fun qualifiedRowDoesNotResumeSameIdWithDifferentHashOrSourceContext() {
        val song = scenarios.first().queue.first()
        val controller = FakePlayerController(queue = listOf(song), initiallyPlaying = false)
        val typed = listOf(PlaybackQueueEntry(song = song.copy(hash = "different-hash"),
            source = PlaybackQueueSource.RemoteCatalog, sourceContext = PlaybackSourceContext.RemoteResolution))
        var queues = 0
        var toggles = 0
        val result = dispatchCollectionSongRowPlayback(
            collectionQueue = listOf(typed.single().song!!), selectedIndex = 0,
            playerState = controller.state,
            onPlayQueue = { _, _ -> queues++ },
            onToggleCurrentSong = { toggles++ },
            qualifiedQueueEntries = typed,
        )
        assertEquals(CollectionSongRowPlaybackResult.StartedSelectedSong, result)
        assertEquals(1, queues)
        assertEquals(0, toggles)
        assertFalse(isCurrentCollectionSongRow(controller.state, typed.single().song!!, 0, typed))
        assertTrue(isCurrentCollectionSongRow(controller.state, song, 0,
            listOf(controller.state.currentOccurrence!!)))
    }

    @Test
    fun nonCurrentRowStartsSelectedSongForEveryMigratedProductionCaller() {
        scenarios.forEach { scenario ->
            val controller = FakePlayerController(
                queue = scenario.queue,
                initialQueueIndex = 0,
                initialPositionMs = 31_000L,
                initiallyPlaying = false,
            )

            val result = dispatch(
                scenario = scenario,
                controller = controller,
                selectedIndex = 1,
            )

            assertEquals(scenario.name, CollectionSongRowPlaybackResult.StartedSelectedSong, result)
            assertEquals(scenario.name, scenario.queue, controller.state.queue)
            assertEquals(scenario.name, 1, controller.state.currentQueueIndex)
            assertEquals(scenario.name, scenario.queue[1], controller.state.currentSong)
            assertEquals(scenario.name, 0L, controller.state.currentPositionMs)
            assertTrue(scenario.name, controller.state.isPlaying)
        }
    }

    @Test
    fun currentPlayingRowPausesWithoutReplacingItsExistingQueue() {
        scenarios.forEach { scenario ->
            val selectedSong = scenario.queue[1]
            val sourceQueue = listOf(selectedSong, unrelatedSong("${scenario.name}-other"))
            val controller = FakePlayerController(
                queue = sourceQueue,
                initialQueueIndex = 0,
                initialPositionMs = 41_000L,
                initiallyPlaying = true,
            )

            val result = dispatch(
                scenario = scenario,
                controller = controller,
                selectedIndex = 1,
            )

            assertEquals(scenario.name, CollectionSongRowPlaybackResult.ToggledCurrentSong, result)
            assertFalse(scenario.name, controller.state.isPlaying)
            assertSame(scenario.name, sourceQueue, controller.state.queue)
            assertEquals(scenario.name, 0, controller.state.currentQueueIndex)
            assertEquals(scenario.name, 41_000L, controller.state.currentPositionMs)
        }
    }

    @Test
    fun currentPausedRowResumesWithoutReplacingItsExistingQueue() {
        scenarios.forEach { scenario ->
            val selectedSong = scenario.queue[1]
            val sourceQueue = listOf(selectedSong, unrelatedSong("${scenario.name}-other"))
            val controller = FakePlayerController(
                queue = sourceQueue,
                initialQueueIndex = 0,
                initialPositionMs = 41_000L,
                initiallyPlaying = false,
            )

            val result = dispatch(
                scenario = scenario,
                controller = controller,
                selectedIndex = 1,
            )

            assertEquals(scenario.name, CollectionSongRowPlaybackResult.ToggledCurrentSong, result)
            assertTrue(scenario.name, controller.state.isPlaying)
            assertSame(scenario.name, sourceQueue, controller.state.queue)
            assertEquals(scenario.name, 0, controller.state.currentQueueIndex)
            assertEquals(scenario.name, 41_000L, controller.state.currentPositionMs)
        }
    }

    @Test
    fun invalidRowDoesNotTouchTheRootController() {
        val scenario = scenarios.first()
        val controller = FakePlayerController(queue = scenario.queue, initiallyPlaying = true)
        val before = controller.state

        val result = dispatch(scenario, controller, selectedIndex = -1)

        assertEquals(CollectionSongRowPlaybackResult.IgnoredInvalidSelection, result)
        assertSame(before, controller.state)
    }

    @Test
    fun unresolvedCatalogRowStillStartsTheExistingPlaybackAttemptPath() {
        val base = FakeSearchResultsData.resolve("where i stand").songs.take(2).map(SearchSongResult::song)
        val queue = listOf(
            base[0],
            base[1].copy(playbackAccess = PlaybackAccess.Unresolved),
        )
        val controller = FakePlayerController(listOf(unrelatedSong("currently-playing")), initiallyPlaying = true)

        val result = dispatchCollectionSongRowPlayback(
            collectionQueue = queue,
            selectedIndex = 1,
            playerState = controller.state,
            onPlayQueue = controller::playQueue,
            onToggleCurrentSong = controller::togglePlayPause,
        )

        assertEquals(CollectionSongRowPlaybackResult.StartedSelectedSong, result)
        assertEquals(queue, controller.state.queue)
        assertTrue(controller.state.currentSong?.playbackAccess is PlaybackAccess.Unresolved)
    }

    private fun dispatch(
        scenario: Scenario,
        controller: FakePlayerController,
        selectedIndex: Int,
    ): CollectionSongRowPlaybackResult = dispatchCollectionSongRowPlayback(
        collectionQueue = scenario.queue,
        selectedIndex = selectedIndex,
        playerState = controller.state,
        onPlayQueue = controller::playQueue,
        onToggleCurrentSong = controller::togglePlayPause,
    )

    private data class Scenario(val name: String, val queue: List<Song>)

    private val scenarios: List<Scenario>
        get() = listOf(
            Scenario("Favorites", FakeFavoritesData.songs),
            Scenario("Recent", FakeRecentPlaybackData.songEntries.map(RecentSongEntry::song)),
            Scenario(
                "Local",
                FakeLocalDownloadData.tracks(LocalDownloadSection.Local).map(LocalDownloadTrack::asPlaybackSong),
            ),
            Scenario(
                "Download",
                FakeLocalDownloadData.tracks(LocalDownloadSection.Downloaded).map(LocalDownloadTrack::asPlaybackSong),
            ),
            Scenario("Playlist Detail", FakePlaylistDetailData.allDetails.first().tracks),
            Scenario(
                "Listening Rank",
                listeningRankQueue(Stage1ListeningRankData.entries(ListeningRankPeriod.Recent7Days)),
            ),
            Scenario(
                "Search Results / Songs",
                FakeSearchResultsData.resolve("where i stand").songs.map(SearchSongResult::song),
            ),
        ).also { values ->
            check(values.all { it.queue.size >= 2 })
        }

    private fun unrelatedSong(id: String) = Song(
        id = id,
        hash = null,
        title = "Other",
        artist = "Other",
        album = null,
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
}
