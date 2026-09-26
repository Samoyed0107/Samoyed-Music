package com.wenking.samoyedmusic

import com.wenking.samoyedmusic.core.navigation.AppDestination
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2SemanticIntegrationTest {
    private val productionRoot = File("src/main/java/com/wenking/samoyedmusic")

    @Test
    fun wave2RoutesCoexistAsCanonicalFamilies() {
        val fixedRoutes = linkedMapOf(
            AppDestination.Profile to "profile",
            AppDestination.ListeningRank to "my/listening-rank",
            AppDestination.PrivateMusicCloud to "my/cloud",
            AppDestination.PrivateMusicCloudSearch to "my/cloud/search",
            AppDestination.PrivateMusicCloudUpload to "my/cloud/upload",
            AppDestination.FullPlayer to "player/full",
            AppDestination.ImmersiveLyrics to "player/lyrics",
        )

        fixedRoutes.forEach { (destination, route) ->
            assertEquals(route, destination.route)
            assertSame(destination, AppDestination.fromRoute(route))
        }
        listOf(
            AppDestination.ArtistDetail.routeFor("artist-1") to AppDestination.ArtistDetail,
            AppDestination.AlbumDetail.routeFor("album-1") to AppDestination.AlbumDetail,
            AppDestination.PlaylistDetail.routeFor("playlist-1") to AppDestination.PlaylistDetail,
            AppDestination.VideoPlayback.routeFor("video-1") to AppDestination.VideoPlayback,
            AppDestination.FullscreenVideoPlayback.routeFor("video-1") to AppDestination.FullscreenVideoPlayback,
        ).forEach { (route, destination) ->
            assertSame(destination, AppDestination.fromRoute(route))
        }
    }

    @Test
    fun navHostKeepsProfileRankCloudAndPlayerWiringTogether() {
        val nav = source("core/navigation/KcpNavHost.kt")

        listOf(
            "Profile",
            "ListeningRank",
            "PrivateMusicCloud",
            "PrivateMusicCloudSearch",
            "PrivateMusicCloudUpload",
            "FullPlayer",
            "ImmersiveLyrics",
        ).forEach { destination ->
            assertEquals(
                1,
                Regex("composable\\(\\s*(?:route = )?AppDestination\\.$destination\\.route").findAll(nav).count(),
            )
        }
        assertEquals(0, Regex("val listeningRankState = remember \\{ Stage1ListeningRankState\\(\\) }").findAll(nav).count())
        assertTrue(nav.contains("listeningRankState: ListeningRankState"))
        assertTrue(nav.contains("cloudReadState: CloudReadState"))
        assertFalse(nav.contains("defaultStage1CloudLibraryState"))
        assertEquals(1, Regex("val recentPlaybackStateOwner = remember\\(context\\.applicationContext\\)").findAll(nav).count())
        assertTrue(nav.contains("RecentPlaybackStateOwner(ProductionPlaybackHistoryRepositoryProvider.get(context.applicationContext))"))
        assertTrue(nav.contains("projection = recentProjection"))
        assertTrue(nav.contains("recentPlaybackStateOwner.removeSongs(keys)"))
        assertFalse(nav.contains("defaultStage1RecentPlaybackHistoryState"))
        assertEquals(2, Regex("lyricTypography = settingsUiState.pageLyricsTypography").findAll(nav).count())
        assertTrue(nav.contains("onPlayQueue = onCloudPlayQueue"))
        assertTrue(nav.contains("onSongActionRequest = resolvedSongActionRequest"))
    }

    @Test
    fun integratedFeaturesConsumeSharedGatesAndRootOwners() {
        val app = source("SamoyedMusicApp.kt")
        val activity = source("MainActivity.kt")
        val playbackOwner = source("playback/PlaybackConnectionViewModel.kt")
        val localDownload = source("feature/localmusic/LocalDownloadScreen.kt")
        val featureSources = listOf(
            source("feature/profile/ProfileScreen.kt"),
            source("feature/listeningrank/ListeningRankScreen.kt"),
            source("feature/cloud/CloudScreens.kt"),
        )

        featureSources.forEach { source -> assertTrue(source.contains("AccountCapabilityGate")) }
        assertEquals(1, Regex("AccountSessionController\\(\\)").findAll(app).count())
        assertFalse(app.contains("FakePlayerController("))
        assertTrue(Regex("fun SamoyedMusicApp\\(\\s*playerController: PlayerController").containsMatchIn(app))
        assertTrue(activity.contains("PlaybackConnectionViewModel"))
        assertTrue(activity.contains("playbackConnectionViewModel.playerController"))
        assertTrue(playbackOwner.contains("class PlaybackConnectionViewModel"))
        assertTrue(playbackOwner.contains("Media3PlaybackController(application)"))
        assertEquals(1, Regex("PlaylistAddCoordinator\\(playlistLibrary\\)").findAll(app).count())
        assertEquals(1, Regex("defaultStage1PlaylistLibraryState\\(\\)").findAll(app).count())
        assertEquals(0, Regex("defaultStage1DownloadLibraryState\\(\\)").findAll(app).count())
        assertTrue(app.contains("val downloadLibrary: ProductionDownloadLibrary = downloadRootViewModel"))
        assertEquals(1, Regex("LocalLibraryProjectionOwner\\.productionFactory\\(context\\.applicationContext\\)").findAll(app).count())
        assertTrue(app.contains("localLibraryProjectionOwner = localLibraryProjectionOwner"))
        assertFalse(app.contains("defaultStage1ExternalLocalLibraryState()"))
        assertFalse(localDownload.contains("LocalMediaCategory.entries"))
        assertFalse(localDownload.contains("onDownloadArtistSongs"))
        assertFalse(localDownload.contains("onDownloadAlbumSongs"))
        assertFalse(localDownload.contains("videos = downloadLibrary.downloadedVideos"))
        assertTrue(localDownload.contains("state = downloadedVideoLibraryState"))
        assertTrue(localDownload.contains("onVideoClick(item.operationId)"))

        val combinedFeatureSources = featureSources.joinToString("\n")
        assertFalse(combinedFeatureSources.contains("AccountSessionController("))
        assertFalse(combinedFeatureSources.contains("FakePlayerController("))
        assertFalse(combinedFeatureSources.contains("PlaylistAddCoordinator("))
    }

    private fun source(relativePath: String): String = productionRoot.resolve(relativePath).readText()
}
