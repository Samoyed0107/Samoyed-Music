package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.myPlaylistSections
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage1PlaylistLibraryStateTest {
    @Test
    fun addRequestPreservesDuplicateCanonicalInputForProductionFailClosedBoundary() {
        val duplicate = song("duplicate")
        val request = requireNotNull(PlaylistAddRequest.of(listOf(duplicate, duplicate)))

        assertEquals(listOf("duplicate", "duplicate"), request.songs.map(Song::id))
    }

    @Test
    fun mySections_separateOwnedFromRootFavoritedReadOnlyPlaylists() {
        val library = library()
        val readOnly = readOnlyPlaylist("external")
        val favorites = FakeFavoriteUiState()

        favorites.togglePlaylistSaved(readOnly)
        val sections = myPlaylistSections(library.ownedPlaylistSummaries, favorites.savedPlaylists)

        assertEquals(listOf("owned-a", "owned-b"), sections.owned.map(PlaylistSummary::id))
        assertEquals(listOf("external"), sections.saved.map(PlaylistSummary::id))
        assertTrue(sections.saved.all { it.writeOwnership == PlaylistWriteOwnership.ReadOnly })

        favorites.togglePlaylistSaved(readOnly)
        assertTrue(myPlaylistSections(library.ownedPlaylistSummaries, favorites.savedPlaylists).saved.isEmpty())
    }

    @Test
    fun createPlaylist_trimsRejectsBlankUsesCollisionFreeIdsAndAppearsEverywhere() {
        val library = library(knownIds = setOf("owned-playlist-0001"))
        val coordinator = PlaylistAddCoordinator(library)
        coordinator.open(PlaylistAddRequest.single(song("request")))

        assertNull(library.createPlaylist("   \t"))
        val created = library.createPlaylist("  新歌单  ")

        assertNotNull(created)
        assertEquals("新歌单", created?.title)
        assertNotEquals("owned-playlist-0001", created?.id)
        assertEquals(1, library.ownedPlaylistSummaries.count { it.id == created?.id })
        assertTrue(coordinator.targets.any { it.playlist.id == created?.id })

        coordinator.selectCreatedPlaylist(requireNotNull(created).id)
        assertTrue(created.id in coordinator.pendingTargetIds)
        assertTrue(coordinator.canSubmit)
    }

    @Test
    fun mySortsUseAllThreeDimensionsWithoutChangingMembership() {
        val alphaSong = song("alpha-song")
        val library = Stage1PlaylistLibraryState(
            initialOwnedPlaylists = listOf(
                owned("b", "Bravo", createdAt = 10, updatedAt = 40),
                owned("a", "Alpha", createdAt = 30, updatedAt = 20),
                owned("c", "Charlie", createdAt = 20, updatedAt = 60),
            ),
            initialMembership = mapOf("a" to listOf(alphaSong)),
        )
        val membershipBefore = library.songs("a")

        assertEquals(listOf("最近更新", "创建时间", "歌单名称"), OwnedPlaylistSort.entries.map { it.label })
        assertEquals(listOf("c", "b", "a"), library.ownedPlaylists.map(OwnedPlaylist::id))
        library.selectSort(OwnedPlaylistSort.CreatedAt)
        assertEquals(listOf("a", "c", "b"), library.ownedPlaylists.map(OwnedPlaylist::id))
        library.selectSort(OwnedPlaylistSort.Title)
        assertEquals(listOf("a", "b", "c"), library.ownedPlaylists.map(OwnedPlaylist::id))
        assertEquals(membershipBefore, library.songs("a"))
    }

    @Test
    fun existingMembership_distinguishesSingleAndBatchNonePartialAll() {
        val one = song("one")
        val two = song("two")
        val three = song("three")
        val library = Stage1PlaylistLibraryState(
            initialOwnedPlaylists = listOf(owned("target", "Target", 1, 1)),
            initialMembership = mapOf("target" to listOf(one, two)),
        )

        assertEquals(ExistingPlaylistMembership.All, library.existingMembership("target", listOf(one)))
        assertEquals(ExistingPlaylistMembership.None, library.existingMembership("target", listOf(three)))
        assertEquals(ExistingPlaylistMembership.All, library.existingMembership("target", listOf(one, two)))
        assertEquals(ExistingPlaylistMembership.Partial, library.existingMembership("target", listOf(two, three)))
        assertEquals(ExistingPlaylistMembership.None, library.existingMembership("target", listOf(three)))
    }

    @Test
    fun submitAddsOnlyMissingSongsWithoutDuplicatesAcrossMultipleTargets() {
        val one = song("one")
        val two = song("two")
        val library = Stage1PlaylistLibraryState(
            initialOwnedPlaylists = listOf(
                owned("target-a", "A", 1, 1),
                owned("target-b", "B", 2, 2),
            ),
            initialMembership = mapOf("target-a" to listOf(one), "target-b" to emptyList()),
        )
        val coordinator = PlaylistAddCoordinator(library)
        coordinator.open(requireNotNull(PlaylistAddRequest.of(listOf(one, two, two))))

        assertEquals(ExistingPlaylistMembership.Partial, coordinator.targets.first { it.playlist.id == "target-a" }.existingMembership)
        assertEquals(ExistingPlaylistMembership.None, coordinator.targets.first { it.playlist.id == "target-b" }.existingMembership)
        coordinator.toggleTarget("target-a")
        coordinator.toggleTarget("target-b")
        val result = coordinator.submit()

        assertEquals(setOf("target-a", "target-b"), result?.requestedTargetIds)
        assertEquals(listOf("two"), result?.addedSongIdsByPlaylistId?.get("target-a"))
        assertEquals(listOf("one", "two"), result?.addedSongIdsByPlaylistId?.get("target-b"))
        assertEquals(listOf("one", "two"), library.songs("target-a").map(Song::id))
        assertEquals(listOf("one", "two"), library.songs("target-b").map(Song::id))
        assertEquals(2, library.songs("target-b").map(Song::id).distinct().size)

        coordinator.open(requireNotNull(PlaylistAddRequest.of(listOf(one, two))))
        assertTrue(coordinator.targets.all { it.existingMembership == ExistingPlaylistMembership.All })
        coordinator.toggleTarget("target-a")
        assertFalse(coordinator.canSubmit)
    }

    @Test
    fun dismissDiscardsPendingTargetsAndPerformsNoWrite() {
        val requestSong = song("request")
        val library = library()
        val before = library.songs("owned-a")
        val coordinator = PlaylistAddCoordinator(library)

        coordinator.open(PlaylistAddRequest.single(requestSong))
        coordinator.toggleTarget("owned-a")
        assertTrue(coordinator.canSubmit)
        coordinator.dismiss()

        assertFalse(coordinator.isOpen)
        assertTrue(coordinator.pendingTargetIds.isEmpty())
        assertEquals(before, library.songs("owned-a"))
    }

    @Test
    fun ownedPlaylistRemovalMutatesTheSameRootMembershipImmediately() {
        val one = song("one")
        val two = song("two")
        val library = Stage1PlaylistLibraryState(
            initialOwnedPlaylists = listOf(owned("target", "Target", 1, 1)),
            initialMembership = mapOf("target" to listOf(one, two)),
        )

        assertEquals(1, library.removeFromPlaylist("target", listOf("one", "missing")))
        assertEquals(listOf("two"), library.songs("target").map(Song::id))
        assertEquals(1, library.summary("target")?.songCount)
    }

    @Test
    fun ownedPlaylistRemovalDoesNotMutatePlaybackState() {
        val one = song("one")
        val two = song("two")
        val library = Stage1PlaylistLibraryState(
            initialOwnedPlaylists = listOf(owned("target", "Target", 1, 1)),
            initialMembership = mapOf("target" to listOf(one, two)),
        )
        val player = FakePlayerController(
            queue = listOf(one, two),
            initialQueueIndex = 0,
            initialPositionMs = 61_000L,
            initiallyPlaying = true,
        )
        val before = player.state

        assertEquals(1, library.removeFromPlaylist("target", listOf(one.id)))

        assertEquals(listOf(two.id), library.songs("target").map(Song::id))
        assertEquals(before, player.state)
    }

    @Test
    fun onlyOwnedPlaylistsBecomeTargetsAndUnknownOrReadOnlyIdsCannotBeWritten() {
        val library = library(knownIds = setOf("read-only"))
        val coordinator = PlaylistAddCoordinator(library)
        val request = PlaylistAddRequest.single(song("request"))

        coordinator.open(request)
        assertEquals(setOf("owned-a", "owned-b"), coordinator.targets.mapTo(linkedSetOf()) { it.playlist.id })
        coordinator.toggleTarget("read-only")
        assertFalse(coordinator.canSubmit)

        val result = library.addToPlaylists(request, listOf("read-only", "owned-a"))
        assertEquals(setOf("owned-a"), result.requestedTargetIds)
        assertTrue(library.songs("read-only").isEmpty())
    }

    private fun library(knownIds: Set<String> = emptySet()): Stage1PlaylistLibraryState =
        Stage1PlaylistLibraryState(
            initialOwnedPlaylists = listOf(
                owned("owned-a", "A", createdAt = 2, updatedAt = 4),
                owned("owned-b", "B", createdAt = 1, updatedAt = 3),
            ),
            initialMembership = emptyMap(),
            knownPlaylistIds = knownIds + setOf("owned-a", "owned-b"),
        )

    private fun owned(
        id: String,
        title: String,
        createdAt: Long,
        updatedAt: Long,
    ) = OwnedPlaylist(id, title, createdAt, updatedAt)

    private fun readOnlyPlaylist(id: String) = PlaylistSummary(
        id = id,
        title = "Read only",
        songCount = 3,
        description = null,
        origin = PlaylistOrigin.DiscoverRecommendation,
        writeOwnership = PlaylistWriteOwnership.ReadOnly,
    )

    private fun song(id: String) = Song(
        id = id,
        hash = "hash-$id",
        title = "Song $id",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
}
