package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.entitydetail.FakeVideoPlaybackController
import com.wenking.samoyedmusic.feature.entitydetail.asFavoriteAlbum
import com.wenking.samoyedmusic.feature.entitydetail.asFavoriteArtist
import com.wenking.samoyedmusic.feature.entitydetail.asFavoriteVideo
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFavoriteEntityStateTest {
    @Test
    fun albumAndVideoBrowseReads_areInvalidatedByRecentFavoriteMutations() {
        val state = favoriteState()
        val recentAlbum = requireNotNull(
            FakeEntityDetailCatalog.album(FakeRecentPlaybackData.albumEntries.first().id),
        )
        val recentVideo = requireNotNull(
            FakeEntityDetailCatalog.video(FakeRecentPlaybackData.videoEntries.first().id),
        )
        val observer = SnapshotStateObserver { command -> command() }
        val albumScope = Any()
        val videoScope = Any()
        var albumInvalidations = 0
        var videoInvalidations = 0

        observer.start()
        try {
            observer.observeReads(albumScope, { albumInvalidations++ }) { state.favoriteAlbums }
            observer.observeReads(videoScope, { videoInvalidations++ }) { state.favoriteVideos }

            state.toggleAlbum(recentAlbum.asFavoriteAlbum())
            state.toggleVideo(recentVideo.asFavoriteVideo())
            Snapshot.sendApplyNotifications()

            assertTrue(albumInvalidations > 0)
            assertTrue(videoInvalidations > 0)
        } finally {
            observer.stop()
        }
    }

    @Test
    fun artistFavorite_isBidirectionalAcrossBrowseAndSourceNeutralDetail() {
        val state = favoriteState()
        val initial = FakeFavoritesData.artists.first()
        val detail = requireNotNull(FakeEntityDetailCatalog.artist(initial.id))

        assertTrue(state.favoriteArtists.any { it.id == initial.id })

        state.toggleArtist(detail.asFavoriteArtist())
        assertFalse(state.favoriteArtists.any { it.id == initial.id })

        state.toggleArtist(detail.asFavoriteArtist())
        assertTrue(state.favoriteArtists.any { it.id == initial.id })

        val otherSource = requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        state.toggleArtist(otherSource.asFavoriteArtist())
        assertTrue(state.favoriteArtists.any { it.id == otherSource.id })
    }

    @Test
    fun albumFavorite_isBidirectionalAndAcceptsRecentCatalogIdentity() {
        val state = favoriteState()
        val initial = FakeFavoritesData.albums.first()
        val detail = requireNotNull(FakeEntityDetailCatalog.album(initial.id))

        assertTrue(state.favoriteAlbums.any { it.id == initial.id })

        state.toggleAlbum(detail.asFavoriteAlbum())
        assertFalse(state.favoriteAlbums.any { it.id == initial.id })

        state.toggleAlbum(detail.asFavoriteAlbum())
        assertTrue(state.favoriteAlbums.any { it.id == initial.id })

        val recentId = FakeRecentPlaybackData.albumEntries.first().id
        val recentRoute = AppDestination.AlbumDetail.routeFor(recentId)
        val recent = requireNotNull(
            FakeEntityDetailCatalog.album(AppDestination.AlbumDetail.albumIdFromRoute(recentRoute)),
        )
        state.toggleAlbum(recent.asFavoriteAlbum())
        assertEquals(recent.id, state.favoriteAlbums.first().id)
        state.toggleAlbum(recent.asFavoriteAlbum())
        assertFalse(state.favoriteAlbums.any { it.id == recent.id })
    }

    @Test
    fun videoFavorite_isBidirectionalAndDoesNotMutateVideoPlayback() {
        val state = favoriteState()
        val initial = FakeFavoritesData.videos.first()
        val detail = requireNotNull(FakeEntityDetailCatalog.video(initial.id))
        val videoController = FakeVideoPlaybackController().also { it.prepare(detail) }
        val playbackBefore = videoController.state

        assertTrue(state.favoriteVideos.any { it.id == initial.id })

        state.toggleVideo(detail.asFavoriteVideo())
        assertFalse(state.favoriteVideos.any { it.id == initial.id })
        assertEquals(playbackBefore, videoController.state)

        state.toggleVideo(detail.asFavoriteVideo())
        assertTrue(state.favoriteVideos.any { it.id == initial.id })
        assertEquals(playbackBefore, videoController.state)

        val recentId = FakeRecentPlaybackData.videoEntries.first().id
        val recentRoute = AppDestination.VideoPlayback.routeFor(recentId)
        val recent = requireNotNull(
            FakeEntityDetailCatalog.video(AppDestination.VideoPlayback.videoIdFromRoute(recentRoute)),
        )
        state.toggleVideo(recent.asFavoriteVideo())
        assertEquals(recent.id, state.favoriteVideos.first().id)
        assertEquals(playbackBefore, videoController.state)
        state.toggleVideo(recent.asFavoriteVideo())
        assertFalse(state.favoriteVideos.any { it.id == recent.id })
        assertEquals(playbackBefore, videoController.state)
    }

    @Test
    fun readOnlyPlaylistSaveRelationshipIsRootOwnedAndBidirectional() {
        val state = favoriteState()
        val playlist = com.wenking.samoyedmusic.core.model.FakePlaylistCatalog.discoverRecommendations.first()

        assertFalse(state.isPlaylistSaved(playlist.id))
        state.togglePlaylistSaved(playlist)
        assertTrue(state.isPlaylistSaved(playlist.id))
        assertEquals(listOf(playlist), state.savedPlaylists)

        state.togglePlaylistSaved(playlist)
        assertFalse(state.isPlaylistSaved(playlist.id))
        assertTrue(state.savedPlaylists.isEmpty())
    }

    @Test
    fun entityFavoriteMutation_doesNotMutateAudioPlayback() {
        val audio = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 2,
            initialPositionMs = 47_000L,
            initiallyPlaying = true,
        )
        val playbackBefore = audio.state
        val state = favoriteState()

        val recentAlbum = requireNotNull(
            FakeEntityDetailCatalog.album(FakeRecentPlaybackData.albumEntries.first().id),
        )
        val recentVideo = requireNotNull(
            FakeEntityDetailCatalog.video(FakeRecentPlaybackData.videoEntries.first().id),
        )
        state.toggleArtist(requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN)).asFavoriteArtist())
        state.toggleAlbum(recentAlbum.asFavoriteAlbum())
        state.toggleVideo(recentVideo.asFavoriteVideo())

        assertEquals(playbackBefore, audio.state)
    }

    @Test
    fun resolvingCanonicalRoutes_doesNotMutateFavoriteMembership() {
        val state = favoriteState()
        val artistsBefore = state.favoriteArtistIds
        val albumsBefore = state.favoriteAlbumIds
        val videosBefore = state.favoriteVideoIds

        requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        requireNotNull(FakeEntityDetailCatalog.album(FakeRecentPlaybackData.albumEntries.first().id))
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeRecentPlaybackData.videoEntries.first().id))
        FakeVideoPlaybackController().prepare(video)

        assertEquals(artistsBefore, state.favoriteArtistIds)
        assertEquals(albumsBefore, state.favoriteAlbumIds)
        assertEquals(videosBefore, state.favoriteVideoIds)
    }

    private fun favoriteState() = FakeFavoriteUiState(
        initialFavoriteSongs = FakeFavoritesData.songs,
        initialFavoriteArtists = FakeFavoritesData.artists,
        initialFavoriteAlbums = FakeFavoritesData.albums,
        initialFavoriteVideos = FakeFavoritesData.videos,
    )
}
