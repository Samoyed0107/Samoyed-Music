package com.wenking.samoyedmusic.core.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRouteTransitionsTest {
    @Test fun regularPopDurationUsesExistingPhonePadWidthPolicy() {
        for (route in listOf(
            AppDestination.Search.route,
            AppDestination.Settings.route,
            AppDestination.Favorites.route,
            AppDestination.PlaylistDetail.route,
            AppDestination.AlbumDetail.route,
            AppDestination.ArtistDetail.route,
        )) {
            assertEquals("Phone: $route", 366, sideSwipePopDurationMillis(route, isPad = false))
            assertEquals("Pad: $route", 413, sideSwipePopDurationMillis(route, isPad = true))
        }
    }

    @Test fun mvSinglePopKeepsOriginal280MsOnBothDeviceTypes() {
        for (route in listOf(
            AppDestination.VideoPlayback.route,
            AppDestination.RemoteVideoPlayback.route,
            AppDestination.DownloadedVideoPlayback.route,
        )) {
            assertEquals(280, sideSwipePopDurationMillis(route, isPad = false))
            assertEquals(280, sideSwipePopDurationMillis(route, isPad = true))
        }
    }

    @Test fun secondaryPagesPopInteractivelyWithOneSharedSlideOwner() {
        val secondary = listOf(
            AppDestination.Search.route,
            AppDestination.Settings.route,
            AppDestination.SettingsAccount.route,
            AppDestination.Favorites.route,
            AppDestination.LocalDownload.route,
            AppDestination.PrivateMusicCloud.route,
            AppDestination.PrivateMusicCloudSearch.route,
            AppDestination.PrivateMusicCloudUploads.route,
            AppDestination.RecentPlayback.route,
            AppDestination.ListeningRank.route,
            AppDestination.PlaylistDetail.route,
            AppDestination.AlbumDetail.route,
            AppDestination.ArtistDetail.route,
            AppDestination.Profile.route,
            AppDestination.LocalArtistSongs.route,
            AppDestination.DownloadAlbumSongs.route,
        )
        secondary.forEach { source ->
            assertTrue("Missing slide owner: $source", isSideSwipePop(source, AppDestination.Library.route))
            assertEquals(EnterTransition.None, rootSideSwipePopEnter(source, AppDestination.Library.route))
            assertNotEquals(ExitTransition.None, rootSideSwipePopExit(source, AppDestination.Library.route))
        }
        assertTrue(isSideSwipePop(AppDestination.PlaylistDetail.route, AppDestination.Search.route))
        assertTrue(isSideSwipePop(AppDestination.Search.route, AppDestination.Discover.route))
    }

    @Test fun singleMvPopsToItsRealSourceButFullscreenDoesNotSideSwipe() {
        for (single in listOf(
            AppDestination.VideoPlayback.route,
            AppDestination.RemoteVideoPlayback.route,
            AppDestination.DownloadedVideoPlayback.route,
        )) {
            assertTrue(isSideSwipePop(single, AppDestination.Search.route))
            assertEquals(EnterTransition.None, rootSideSwipePopEnter(single, AppDestination.Search.route))
            assertNotEquals(ExitTransition.None, rootSideSwipePopExit(single, AppDestination.Search.route))
        }
        assertFalse(isSideSwipePop(AppDestination.RemoteFullscreenVideoPlayback.route, AppDestination.RemoteVideoPlayback.route))
        assertFalse(isSideSwipePop(AppDestination.DownloadedFullscreenVideoPlayback.route, AppDestination.DownloadedVideoPlayback.route))
        assertFalse(isSideSwipePop(AppDestination.FullscreenVideoPlayback.route, AppDestination.VideoPlayback.route))
    }

    @Test fun playerModesTopLevelAndEmptyStackDoNotSideSwipe() {
        val excluded = listOf(
            AppDestination.FullPlayer.route to AppDestination.Library.route,
            AppDestination.FullPlayer.route to AppDestination.ImmersiveLyrics.route,
            AppDestination.ImmersiveLyrics.route to AppDestination.FullPlayer.route,
            AppDestination.Library.route to AppDestination.Discover.route,
            AppDestination.Discover.route to AppDestination.Library.route,
            AppDestination.Library.route to AppDestination.Settings.route,
            AppDestination.Settings.route to AppDestination.FullPlayer.route,
            null to AppDestination.Library.route,
            AppDestination.Settings.route to null,
        )
        excluded.forEach { (from, to) ->
            assertFalse("$from -> $to must keep its existing owner", isSideSwipePop(from, to))
        }
    }

    @Test fun navHostPopTransitionsDriveSystemGestureAndButtonBackWithoutCustomTouchInterception() {
        val source = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(source.contains("popExitTransition = {"))
        assertTrue(source.contains("rootSideSwipePopExit("))
        assertTrue(source.contains("isPad = playerConfiguration.smallestScreenWidthDp >= 600"))
        assertTrue(source.contains("popEnterTransition = { rootSideSwipePopEnter("))
        assertFalse(source.contains("predictivePopExitTransition ="))
        assertFalse(source.contains("predictivePopEnterTransition ="))
    }

    @Test fun miniFullHasOnlyItsOwnMorphOnOpenAndPop() {
        for (source in listOf(AppDestination.Discover.route, AppDestination.Library.route, AppDestination.Search.route)) {
            assertEquals(EnterTransition.None, rootMediaEnter(source, AppDestination.FullPlayer.route))
            assertEquals(ExitTransition.None, rootMediaExit(source, AppDestination.FullPlayer.route))
            assertEquals(EnterTransition.None, rootMediaEnter(AppDestination.FullPlayer.route, source))
            assertEquals(ExitTransition.None, rootMediaExit(AppDestination.FullPlayer.route, source))
        }
    }

    @Test fun remoteAndDownloadedVideoDoNotCrossfadeSurfaceViews() {
        val videoPairs = listOf(
            AppDestination.RemoteVideoPlayback.route to AppDestination.RemoteFullscreenVideoPlayback.route,
            AppDestination.DownloadedVideoPlayback.route to AppDestination.DownloadedFullscreenVideoPlayback.route,
            AppDestination.RemoteVideoPlayback.route to AppDestination.Search.route,
            AppDestination.DownloadedVideoPlayback.route to AppDestination.Library.route,
        )
        videoPairs.forEach { (source, destination) ->
            assertTrue(hasIndependentMediaTransition(source, destination))
            assertEquals(EnterTransition.None, rootMediaEnter(source, destination))
            assertEquals(ExitTransition.None, rootMediaExit(source, destination))
            assertEquals(EnterTransition.None, rootMediaEnter(destination, source))
            assertEquals(ExitTransition.None, rootMediaExit(destination, source))
        }
    }

    @Test fun otherNavigationKeepsExistingCrossfadeAndPrimaryTabMotion() {
        assertFalse(hasIndependentMediaTransition(AppDestination.Discover.route, AppDestination.Settings.route))
        assertNotEquals(EnterTransition.None, rootMediaEnter(AppDestination.Discover.route, AppDestination.Settings.route))
        assertNotEquals(ExitTransition.None, rootMediaExit(AppDestination.Discover.route, AppDestination.Settings.route))
        assertNotEquals(EnterTransition.None, primaryTabEnter(AppDestination.Discover.route, AppDestination.Library.route))
        assertNotEquals(ExitTransition.None, primaryTabExit(AppDestination.Discover.route, AppDestination.Library.route))
    }
}
