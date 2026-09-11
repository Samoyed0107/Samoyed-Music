package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.library.components.sortCollectionItems
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class PlaylistQueueOrderingRepairTest {
    private val template = FakePlaylistDetailData.allDetails.first().tracks.first()

    @Test
    fun ownedNameSortUsesOneEffectiveQueueForRowPlayAndBothPlayAllEntryPoints() {
        val sourceTracks = listOf(
            track("c", "C"),
            track("a", "A"),
            track("b", "B"),
        )
        val options = playlistSortOptions(sourceTracks)
        val nameSort = CollectionSortState.create(options).select("song_name", options)
        val effectiveQueue = sortCollectionItems(sourceTracks, nameSort, options)
        val rows = playlistTrackRows("owned-sort", effectiveQueue)

        assertEquals(listOf("A", "B", "C"), effectiveQueue.map(Song::title))
        assertEquals(listOf(0, 1, 2), rows.map(PlaylistTrackRow::queueIndex))

        val rowController = FakePlayerController(queue = listOf(track("seed-row", "Seed")))
        dispatchCollectionSongRowPlayback(
            collectionQueue = effectiveQueue,
            selectedIndex = rows[1].queueIndex,
            playerState = rowController.state,
            onPlayQueue = rowController::playQueue,
            onToggleCurrentSong = rowController::togglePlayPause,
        )
        assertEquals(effectiveQueue, rowController.state.queue)
        assertEquals(1, rowController.state.currentQueueIndex)
        assertEquals("B", rowController.state.currentSong?.title)

        val playAllController = FakePlayerController(queue = listOf(track("seed-all", "Seed")))
        playAllController.playQueue(effectiveQueue, 0)
        assertEquals(effectiveQueue, playAllController.state.queue)
        assertEquals(0, playAllController.state.currentQueueIndex)
        assertEquals("A", playAllController.state.currentSong?.title)

        val screen = File(
            "src/main/java/com/wenking/samoyedmusic/feature/playlist/PlaylistDetailScreen.kt",
        ).readText()
        assertEquals(2, Regex("onPlayQueue\\(sortedTracks, 0\\)").findAll(screen).count())
        assertFalse(screen.contains("onPlayQueue(displayedTracks, 0)"))
    }

    @Test
    fun sortedDuplicateOccurrencesRemainDistinctAndUseTheSameQueueForPlayback() {
        val duplicate = track("x", "X")
        val sourceTracks = listOf(
            track("b", "B"),
            duplicate,
            duplicate,
            track("a", "A"),
        )
        val options = playlistSortOptions(sourceTracks)
        val nameSort = CollectionSortState.create(options).select("song_name", options)
        val effectiveQueue = sortCollectionItems(sourceTracks, nameSort, options)
        val rows = playlistTrackRows("owned-duplicates", effectiveQueue)
        val duplicateRows = rows.filter { row -> row.song.id == duplicate.id }

        assertEquals(listOf("A", "B", "X", "X"), effectiveQueue.map(Song::title))
        assertEquals(4, effectiveQueue.size)
        assertEquals(listOf(2, 3), duplicateRows.map(PlaylistTrackRow::queueIndex))
        assertEquals(2, duplicateRows.map(PlaylistTrackRow::occurrenceKey).distinct().size)

        val rowController = FakePlayerController(queue = listOf(track("seed-duplicate", "Seed")))
        dispatchCollectionSongRowPlayback(
            collectionQueue = effectiveQueue,
            selectedIndex = duplicateRows[1].queueIndex,
            playerState = rowController.state,
            onPlayQueue = rowController::playQueue,
            onToggleCurrentSong = rowController::togglePlayPause,
        )
        assertEquals(effectiveQueue, rowController.state.queue)
        assertEquals(3, rowController.state.currentQueueIndex)

        val playAllController = FakePlayerController(queue = listOf(track("seed-duplicate-all", "Seed")))
        playAllController.playQueue(effectiveQueue, 0)
        assertEquals(effectiveQueue, playAllController.state.queue)
        assertEquals(2, playAllController.state.queue.count { song -> song.id == duplicate.id })
        assertEquals(0, playAllController.state.currentQueueIndex)
    }

    @Test
    fun defaultSortAndReadOnlyCapabilityPreserveSourceOrder() {
        val sourceTracks = listOf(
            track("a", "A"),
            track("b", "B"),
            track("c", "C"),
        )
        val options = playlistSortOptions(sourceTracks)
        val defaultSort = CollectionSortState.create(options)
        val effectiveQueue = sortCollectionItems(sourceTracks, defaultSort, options)
        val rows = playlistTrackRows("remote-read-only", effectiveQueue)
        val remote = PlaylistSummary(
            id = "remote-read-only",
            title = "Remote",
            songCount = sourceTracks.size,
            description = null,
            origin = PlaylistOrigin.RemoteCatalog,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        )

        assertFalse(playlistCollectionCapabilities(remote).canSort)
        assertEquals(sourceTracks, effectiveQueue)

        val rowController = FakePlayerController(queue = listOf(track("seed-source-row", "Seed")))
        dispatchCollectionSongRowPlayback(
            collectionQueue = effectiveQueue,
            selectedIndex = rows[1].queueIndex,
            playerState = rowController.state,
            onPlayQueue = rowController::playQueue,
            onToggleCurrentSong = rowController::togglePlayPause,
        )
        assertEquals(sourceTracks, rowController.state.queue)
        assertEquals(1, rowController.state.currentQueueIndex)

        val playAllController = FakePlayerController(queue = listOf(track("seed-source-all", "Seed")))
        playAllController.playQueue(effectiveQueue, 0)
        assertEquals(sourceTracks, playAllController.state.queue)
        assertEquals(0, playAllController.state.currentQueueIndex)
    }

    private fun track(id: String, title: String): Song = template.copy(
        id = id,
        hash = "hash-$id",
        title = title,
        artist = "Artist $title",
    )
}
