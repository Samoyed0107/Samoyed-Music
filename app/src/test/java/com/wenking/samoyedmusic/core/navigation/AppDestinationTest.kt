package com.wenking.samoyedmusic.core.navigation

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppDestinationTest {
    @Test
    fun login_usesOneExactCanonicalRoute() {
        assertEquals("login", AppDestination.Login.route)
        assertEquals(AppDestination.Login, AppDestination.fromRoute("login"))
        assertNull(AppDestination.fromRoute("login/qr"))
        assertNull(AppDestination.fromRoute("login/phone"))
        assertNull(AppDestination.fromRoute("account/login"))
    }

    @Test
    fun search_requiresExactSecondaryRoute() {
        assertEquals(AppDestination.Search, AppDestination.fromRoute("search"))
        assertNull(AppDestination.fromRoute("discover/search"))
        assertNull(AppDestination.fromRoute("search/results"))
        assertNull(AppDestination.fromRoute("prefix/search"))
    }

    @Test
    fun discoverSecondaryRoutes_areExactAndRecognitionIsDedicated() {
        val routes = mapOf(
            "discover/more" to AppDestination.DiscoverMore,
            "discover/daily" to AppDestination.DailyRecommendation,
            "discover/ranking" to AppDestination.DiscoverRanking,
            "discover/recommend/playlists" to AppDestination.DiscoverPlaylistRecommendations,
            "discover/recommend/albums" to AppDestination.DiscoverAlbumRecommendations,
            "discover/recommend/new-songs" to AppDestination.DiscoverNewSongRecommendations,
            "discover/recognition" to AppDestination.Recognition,
        )
        routes.forEach { (route, destination) -> assertEquals(destination, AppDestination.fromRoute(route)) }
        assertNull(AppDestination.fromRoute("discover/style"))
        assertNull(AppDestination.fromRoute("discover/recognition/result"))
    }

    @Test
    fun immersiveLyrics_requiresExactSecondaryRoute() {
        assertEquals(
            AppDestination.ImmersiveLyrics,
            AppDestination.fromRoute("player/lyrics"),
        )
        assertNull(AppDestination.fromRoute("player/lyrics/extra"))
        assertNull(AppDestination.fromRoute("prefix/player/lyrics"))
        assertNull(AppDestination.fromRoute("player/lyrics-preview"))
    }

    @Test
    fun playlistDetail_buildsAndParsesSourceNeutralRoute() {
        val route = AppDestination.PlaylistDetail.routeFor("playlist-healing")

        assertEquals("playlist/playlist-healing", route)
        assertEquals("playlist-healing", AppDestination.PlaylistDetail.playlistIdFromRoute(route))
        assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute(route))
    }

    @Test
    fun playlistDetail_roundTripsCanonicalRemotePlaylistIdentity() {
        val ref = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Playlist,
            nativeId = "mix_playlist/中文_42",
        )
        val route = AppDestination.PlaylistDetail.routeFor(ref.canonicalId())
        val routeId = AppDestination.PlaylistDetail.playlistIdFromRoute(route)

        assertEquals(ref.canonicalId(), routeId)
        assertEquals(ref, routeId?.let(RemoteCatalogRef::parseCanonicalId))
        assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute(route))
    }

    @Test
    fun playlistDetail_rejectsLegacyAndInvalidRoutes() {
        assertNull(AppDestination.PlaylistDetail.playlistIdFromRoute("my/playlist/night-cycle"))
        assertNull(
            AppDestination.PlaylistDetail.playlistIdFromRoute(
                "search/playlist/search-playlist-where-i-stand-01",
            ),
        )
        assertNull(
            AppDestination.fromRoute("search/playlist/search-playlist-where-i-stand-01"),
        )
        assertNull(AppDestination.PlaylistDetail.playlistIdFromRoute("playlist/"))
        assertNull(AppDestination.PlaylistDetail.playlistIdFromRoute("playlist/a/b"))
        assertThrows(IllegalArgumentException::class.java) {
            AppDestination.PlaylistDetail.routeFor("")
        }
    }

    @Test
    fun entityDetails_buildAndParseCanonicalSourceNeutralRoutes() {
        val routes = mapOf(
            AppDestination.ArtistDetail to AppDestination.ArtistDetail.routeFor("artist-lin-lan"),
            AppDestination.AlbumDetail to AppDestination.AlbumDetail.routeFor("album-tides"),
            AppDestination.VideoPlayback to AppDestination.VideoPlayback.routeFor("video-night-travel"),
            AppDestination.FullscreenVideoPlayback to AppDestination.FullscreenVideoPlayback.routeFor("video-night-travel"),
            AppDestination.LocalArtistSongs to AppDestination.LocalArtistSongs.routeFor("local-artist-jay"),
            AppDestination.LocalAlbumSongs to AppDestination.LocalAlbumSongs.routeFor("local-album-november-chopin"),
            AppDestination.DownloadArtistSongs to AppDestination.DownloadArtistSongs.routeFor("download-artist-ab12"),
            AppDestination.DownloadAlbumSongs to AppDestination.DownloadAlbumSongs.routeFor("download-album-cd34"),
        )

        assertEquals("artist/artist-lin-lan", routes.getValue(AppDestination.ArtistDetail))
        assertEquals("album/album-tides", routes.getValue(AppDestination.AlbumDetail))
        assertEquals("video/video-night-travel", routes.getValue(AppDestination.VideoPlayback))
        assertEquals("video/video-night-travel/fullscreen", routes.getValue(AppDestination.FullscreenVideoPlayback))
        assertEquals("local/artist/local-artist-jay", routes.getValue(AppDestination.LocalArtistSongs))
        assertEquals("local/album/local-album-november-chopin", routes.getValue(AppDestination.LocalAlbumSongs))
        assertEquals("download/artist/download-artist-ab12", routes.getValue(AppDestination.DownloadArtistSongs))
        assertEquals("download/album/download-album-cd34", routes.getValue(AppDestination.DownloadAlbumSongs))
        routes.forEach { (destination, route) -> assertEquals(destination, AppDestination.fromRoute(route)) }
    }

    @Test
    fun entityDetails_rejectOriginSpecificAndMalformedRoutes() {
        listOf(
            "favorites/artist/artist-lin-lan",
            "recent/album/album-tides",
            "favorites/video/video-night-travel",
            "local/artist-detail/local-artist-jay",
            "video/video-night-travel/fullscreen/extra",
        ).forEach { assertNull(AppDestination.fromRoute(it)) }
        assertThrows(IllegalArgumentException::class.java) { AppDestination.ArtistDetail.routeFor("bad/id") }
        assertThrows(IllegalArgumentException::class.java) { AppDestination.VideoPlayback.routeFor("") }
        assertThrows(IllegalArgumentException::class.java) { AppDestination.LocalArtistSongs.routeFor("local-artist:DOU DOU") }
        assertThrows(IllegalArgumentException::class.java) { AppDestination.LocalAlbumSongs.routeFor("未知专辑|未知歌手") }
    }

    @Test
    fun fullscreenRoute_keepsSingleVideoIdentityAndPlaylistRouteStaysUnique() {
        val videoId = "video-night-travel"
        assertEquals(videoId, AppDestination.VideoPlayback.videoIdFromRoute(AppDestination.VideoPlayback.routeFor(videoId)))
        assertEquals(videoId, AppDestination.FullscreenVideoPlayback.videoIdFromRoute(AppDestination.FullscreenVideoPlayback.routeFor(videoId)))
        assertNull(AppDestination.VideoPlayback.videoIdFromRoute(AppDestination.FullscreenVideoPlayback.routeFor(videoId)))
        assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute("playlist/only-canonical-detail"))
        assertNull(AppDestination.fromRoute("recent/playlist/only-canonical-detail"))
    }

    @Test
    fun downloadedVideoGraph_roundTripsOnlyStableOperationIdentity() {
        val operationId = VideoDownloadOperationId("vdo_0123456789abcdef0123456789abcdef")
        val route = AppDestination.DownloadedVideoGraph.routeFor(operationId.value)

        assertEquals("video/downloaded/${operationId.value}", route)
        assertEquals(operationId.value, AppDestination.DownloadedVideoGraph.operationIdFromRoute(route))
        assertEquals(AppDestination.DownloadedVideoPlayback, AppDestination.fromRoute(AppDestination.DownloadedVideoPlayback.route))
        assertEquals(
            AppDestination.DownloadedFullscreenVideoPlayback,
            AppDestination.fromRoute(AppDestination.DownloadedFullscreenVideoPlayback.route),
        )
        assertNull(AppDestination.DownloadedVideoGraph.operationIdFromRoute(AppDestination.DownloadedVideoPlayback.route))
        assertNull(AppDestination.DownloadedVideoGraph.operationIdFromRoute(AppDestination.DownloadedFullscreenVideoPlayback.route))
        assertNull(AppDestination.DownloadedVideoGraph.operationIdFromRoute("video/downloaded/"))
        assertNull(AppDestination.DownloadedVideoGraph.operationIdFromRoute("video/downloaded/short"))
        assertNull(AppDestination.DownloadedVideoGraph.operationIdFromRoute("video/downloaded/${operationId.value}/extra"))
    }

    @Test
    fun downloadedVideoGraph_rejectsUriProviderAndMetadataMaterial() {
        listOf(
            "content://media/external_primary/video/media/42",
            "https://fsmvpc.kugou.com/provider.mp4",
            "{\"title\":\"MV\"}",
            "kugou:video:17737761",
            "bad/id",
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                AppDestination.DownloadedVideoGraph.routeFor(invalid)
            }
        }
    }

    @Test
    fun settingsSystemRoutes_areCanonicalAndTyped() {
        val messageRoute = AppDestination.MessageDetail.routeFor("welcome")
        val documentRoute = AppDestination.SettingsDocument.routeFor("changelog")
        assertEquals(AppDestination.SettingsAccount, AppDestination.fromRoute("settings/account"))
        assertEquals(AppDestination.MessageCenter, AppDestination.fromRoute("settings/messages"))
        assertEquals(AppDestination.MessageDetail, AppDestination.fromRoute(messageRoute))
        assertEquals("welcome", AppDestination.MessageDetail.messageIdFromRoute(messageRoute))
        assertEquals(AppDestination.SettingsDocument, AppDestination.fromRoute(documentRoute))
        assertEquals("changelog", AppDestination.SettingsDocument.documentIdFromRoute(documentRoute))
        assertNull(AppDestination.fromRoute("settings/messages/welcome/extra"))
    }

    @Test
    fun allWave1Destinations_coexistWithCanonicalSharedEntityRoutes() {
        val routes = listOf(
            AppDestination.SettingsAccount.route,
            AppDestination.MessageCenter.route,
            AppDestination.MessageDetail.routeFor("welcome"),
            AppDestination.SettingsDocument.routeFor("privacy-settings"),
            AppDestination.DiscoverMore.route,
            AppDestination.DailyRecommendation.route,
            AppDestination.DiscoverRanking.route,
            AppDestination.DiscoverPlaylistRecommendations.route,
            AppDestination.DiscoverAlbumRecommendations.route,
            AppDestination.DiscoverNewSongRecommendations.route,
            AppDestination.Recognition.route,
            AppDestination.ArtistDetail.routeFor("artist-lin-lan"),
            AppDestination.PlaylistDetail.routeFor("playlist-healing"),
        )

        assertEquals(routes.size, routes.distinct().size)
        routes.forEach { route -> assertEquals(route, AppDestination.fromRoute(route)?.let { destination ->
            when (destination) {
                AppDestination.MessageDetail -> AppDestination.MessageDetail.routeFor(
                    checkNotNull(AppDestination.MessageDetail.messageIdFromRoute(route)),
                )
                AppDestination.SettingsDocument -> AppDestination.SettingsDocument.routeFor(
                    checkNotNull(AppDestination.SettingsDocument.documentIdFromRoute(route)),
                )
                AppDestination.ArtistDetail -> AppDestination.ArtistDetail.routeFor(
                    checkNotNull(AppDestination.ArtistDetail.artistIdFromRoute(route)),
                )
                AppDestination.PlaylistDetail -> AppDestination.PlaylistDetail.routeFor(
                    checkNotNull(AppDestination.PlaylistDetail.playlistIdFromRoute(route)),
                )
                else -> destination.route
            }
        }) }
    }
}
