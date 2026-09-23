package com.wenking.samoyedmusic

import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerVisibilityTest {
    @Test
    fun normalRoute_allowsMiniPlayerWhenRootQueueIsEmpty() {
        val controller = FakePlayerController(queue = emptyList())

        assertNull(controller.state.currentSong)
        assertTrue(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Library.route,
                destination = AppDestination.Library,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun loginRoute_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = "login/qr",
                destination = null,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun settings_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Settings.route,
                destination = AppDestination.Settings,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun entireSettingsAndMessageSystemFlow_suppressesMiniPlayer() {
        listOf(
            AppDestination.SettingsAccount.route to AppDestination.SettingsAccount,
            AppDestination.MessageCenter.route to AppDestination.MessageCenter,
            AppDestination.MessageDetail.routeFor("welcome") to AppDestination.MessageDetail,
            AppDestination.SettingsDocument.routeFor("changelog") to AppDestination.SettingsDocument,
        ).forEach { (route, destination) ->
            assertFalse(shouldShowMiniPlayer(route, destination, isImeVisible = false))
        }
    }

    @Test
    fun discoverSecondaryRoutes_followNormalMiniPlayerVisibility() {
        listOf(
            AppDestination.DiscoverMore,
            AppDestination.DailyRecommendation,
            AppDestination.DiscoverRanking,
            AppDestination.DiscoverPlaylistRecommendations,
            AppDestination.DiscoverAlbumRecommendations,
            AppDestination.DiscoverNewSongRecommendations,
        ).forEach { destination ->
            assertTrue(shouldShowMiniPlayer(destination.route, destination, isImeVisible = false))
        }
    }

    @Test
    fun recognitionRoute_suppressesCanonicalMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                AppDestination.Recognition.route,
                AppDestination.Recognition,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun fullPlayerRoute_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.FullPlayer.route,
                destination = AppDestination.FullPlayer,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun immersiveLyricsRoute_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.ImmersiveLyrics.route,
                destination = AppDestination.ImmersiveLyrics,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun settingsVisibilityCheck_doesNotMutatePlaybackState() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 42_000L,
            initiallyPlaying = true,
        )
        val stateBeforeEnteringSettings = controller.state

        shouldShowMiniPlayer(
            currentRoute = AppDestination.Settings.route,
            destination = AppDestination.Settings,
            isImeVisible = false,
        )

        assertEquals(stateBeforeEnteringSettings, controller.state)
    }

    @Test
    fun searchWithVisibleIme_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Search.route,
                destination = AppDestination.Search,
                isImeVisible = true,
            ),
        )
    }

    @Test
    fun searchWithHiddenIme_allowsMiniPlayer() {
        assertTrue(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Search.route,
                destination = AppDestination.Search,
                isImeVisible = false,
            ),
        )
    }
    @Test
    fun nonSearchRouteWithVisibleIme_preservesExistingPolicy() {
        assertTrue(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Library.route,
                destination = AppDestination.Library,
                isImeVisible = true,
            ),
        )
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.FullPlayer.route,
                destination = AppDestination.FullPlayer,
                isImeVisible = true,
            ),
        )
    }

    @Test
    fun login_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Login.route,
                destination = AppDestination.Login,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun remoteAndDownloadedVideoRoutes_suppressMiniPlayerWithoutMutatingAudioState() {
        val audioController = FakePlayerController(FakeMusicData.songs, initialQueueIndex = 2, initiallyPlaying = true)
        val before = audioController.state

        assertFalse(shouldShowMiniPlayer(AppDestination.VideoPlayback.route, AppDestination.VideoPlayback, false))
        assertFalse(shouldShowMiniPlayer(AppDestination.FullscreenVideoPlayback.route, AppDestination.FullscreenVideoPlayback, false))
        assertFalse(shouldShowMiniPlayer(AppDestination.RemoteVideoPlayback.route, AppDestination.RemoteVideoPlayback, false))
        assertFalse(shouldShowMiniPlayer(AppDestination.RemoteFullscreenVideoPlayback.route, AppDestination.RemoteFullscreenVideoPlayback, false))
        assertFalse(shouldShowMiniPlayer(AppDestination.DownloadedVideoPlayback.route, AppDestination.DownloadedVideoPlayback, false))
        assertFalse(
            shouldShowMiniPlayer(
                AppDestination.DownloadedFullscreenVideoPlayback.route,
                AppDestination.DownloadedFullscreenVideoPlayback,
                false,
            ),
        )
        assertEquals(before, audioController.state)
    }

    @Test
    fun normalEntityAndLocalDetails_keepMiniPlayer() {
        listOf(
            AppDestination.ArtistDetail,
            AppDestination.AlbumDetail,
            AppDestination.LocalArtistSongs,
            AppDestination.LocalAlbumSongs,
            AppDestination.DownloadArtistSongs,
            AppDestination.DownloadAlbumSongs,
        ).forEach { destination ->
            assertTrue(shouldShowMiniPlayer(destination.route, destination, false))
        }
    }

    @Test
    fun collectionSearch_suppressesMiniPlayerUntilCancel() {
        listOf(
            AppDestination.Favorites,
            AppDestination.RecentPlayback,
            AppDestination.LocalDownload,
            AppDestination.PlaylistDetail,
        ).forEach { destination ->
            assertFalse(
                shouldShowMiniPlayer(
                    currentRoute = destination.route,
                    destination = destination,
                    isImeVisible = false,
                    isCollectionSearchActive = true,
                ),
            )
            assertTrue(
                shouldShowMiniPlayer(
                    currentRoute = destination.route,
                    destination = destination,
                    isImeVisible = false,
                    isCollectionSearchActive = false,
                ),
            )
        }
    }

    @Test
    fun collectionSearchSuppression_isRouteLocalAndDoesNotLeakAfterNavigation() {
        val presentation = CollectionSearchPresentationState()
        presentation.report(AppDestination.PlaylistDetail.route, true)
        assertTrue(presentation.isActiveFor(AppDestination.PlaylistDetail.route))
        assertFalse(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.PlaylistDetail.route,
                destination = AppDestination.PlaylistDetail,
                isImeVisible = false,
                isCollectionSearchActive = true,
            ),
        )
        presentation.onRouteChanged(AppDestination.Library.route)
        assertFalse(presentation.isActiveFor(AppDestination.Library.route))
        assertTrue(
            shouldShowMiniPlayer(
                currentRoute = AppDestination.Library.route,
                destination = AppDestination.Library,
                isImeVisible = false,
                isCollectionSearchActive = false,
            ),
        )
    }
}
