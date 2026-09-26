package com.wenking.samoyedmusic

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.discover.FakeDiscoverData
import com.wenking.samoyedmusic.feature.library.MyMusicSummaryProjection
import com.wenking.samoyedmusic.feature.library.MyMusicSource
import com.wenking.samoyedmusic.feature.cloud.defaultStage1CloudLibraryState
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.localmusic.defaultStage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.localmusic.defaultStage1ExternalLocalLibraryState
import com.wenking.samoyedmusic.feature.localmusic.derivedLocalTracks
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.recent.defaultStage1RecentPlaybackHistoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundationTest {
    @Test
    fun topLevelRoutes_areUnique() {
        val destinations = AppDestination.topLevelDestinations

        assertEquals(2, destinations.size)
        assertEquals(destinations.size, destinations.map { it.route }.distinct().size)
        assertTrue(destinations.all { it.isTopLevel })
    }

    @Test
    fun topLevelRouteLookup_requiresAnExactRoute() {
        assertEquals(AppDestination.Discover, AppDestination.fromRoute("discover"))
        assertEquals(AppDestination.Library, AppDestination.fromRoute("my"))
        assertEquals(AppDestination.Search, AppDestination.fromRoute("search"))
        assertEquals(AppDestination.DiscoverMore, AppDestination.fromRoute("discover/more"))
        assertEquals(AppDestination.DailyRecommendation, AppDestination.fromRoute("discover/daily"))
        assertEquals(AppDestination.DiscoverRanking, AppDestination.fromRoute("discover/ranking"))
        assertEquals(AppDestination.Recognition, AppDestination.fromRoute("discover/recognition"))
        assertEquals(AppDestination.FullPlayer, AppDestination.fromRoute("player/full"))
        assertEquals(AppDestination.ImmersiveLyrics, AppDestination.fromRoute("player/lyrics"))
        assertEquals(AppDestination.Favorites, AppDestination.fromRoute("my/favorites"))
        assertEquals(AppDestination.RecentPlayback, AppDestination.fromRoute("my/recent"))
        assertEquals(AppDestination.LocalDownload, AppDestination.fromRoute("my/local"))
        assertEquals(AppDestination.PrivateMusicCloud, AppDestination.fromRoute("my/cloud"))
        assertEquals(AppDestination.PrivateMusicCloudSearch, AppDestination.fromRoute("my/cloud/search"))
        assertEquals(AppDestination.PrivateMusicCloudUpload, AppDestination.fromRoute("my/cloud/upload"))
        assertEquals(AppDestination.ListeningRank, AppDestination.fromRoute("my/listening-rank"))
        assertEquals(AppDestination.Login, AppDestination.fromRoute("login"))
        assertEquals(AppDestination.Settings, AppDestination.fromRoute("settings"))
        assertEquals(
            AppDestination.PlaylistDetail,
            AppDestination.fromRoute("playlist/night-cycle"),
        )
        assertNull(AppDestination.fromRoute("discover/search"))
        assertNull(AppDestination.fromRoute("playlist/"))
        assertNull(AppDestination.fromRoute("my/playlist/night-cycle"))
        assertNull(AppDestination.fromRoute("settings/about"))
        assertNull(AppDestination.fromRoute("player/lyrics/extra"))
    }

    @Test
    fun fakeSongs_haveUniqueIdsAndValidDurations() {
        val songs = FakeMusicData.songs

        assertTrue(songs.isNotEmpty())
        assertEquals(songs.size, songs.map { it.id }.distinct().size)
        assertTrue(songs.all { it.durationMs == null || it.durationMs > 0 })
    }

    @Test
    fun fakeDiscoverData_matchesFrozenSlotCounts() {
        assertEquals(3, FakeDiscoverData.heroRecommendations.size)
        assertEquals(6, FakeDiscoverData.todaySongs.size)
        assertEquals(6, FakeDiscoverData.recommendations.size)
        assertEquals(12, FakeDiscoverData.moreRecommendations.size)
        assertEquals(
            FakeDiscoverData.todaySongs.size,
            FakeDiscoverData.todaySongs.map { it.id }.distinct().size,
        )
    }

    @Test
    fun myMusicSummary_projectsEachAuthoritativeSongMembershipCount() {
        val favorites = FakeFavoriteUiState(initialFavoriteSongs = FakeFavoritesData.songs)
        val external = defaultStage1ExternalLocalLibraryState()
        val downloads = defaultStage1DownloadLibraryState()
        val localTracks = derivedLocalTracks(external.externalTracks, downloads.downloadedTracks)
        val providerCloudMembershipCount = 3
        val recentHistory = defaultStage1RecentPlaybackHistoryState()
        val projection = MyMusicSummaryProjection(
            favoriteSongCount = favorites.favoriteSongs.size,
            recentSongCount = recentHistory.entries.size,
            localTrackCount = localTracks.size,
            cloudUploadedCount = providerCloudMembershipCount,
        )
        val entries = projection.entries

        assertEquals(4, entries.size)
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertEquals(MyMusicSource.entries.toSet(), entries.map { it.source }.toSet())
        assertEquals(
            "${favorites.favoriteSongs.size}首",
            entries.single { it.source == MyMusicSource.AccountCollection }.countLabel,
        )
        assertEquals(
            "本设备 · ${recentHistory.entries.size}首",
            entries.single { it.source == MyMusicSource.DevicePlaybackHistory }.countLabel,
        )
        assertEquals(
            "本设备 · ${localTracks.size}首",
            entries.single { it.source == MyMusicSource.DeviceLocalMedia }.countLabel,
        )
        assertEquals(
            "${providerCloudMembershipCount}首",
            entries.single { it.source == MyMusicSource.AccountPrivateCloud }.countLabel,
        )
    }

    @Test
    fun myMusicSummary_reprojectsAfterMutableFavoriteMembershipChanges() {
        val favorites = FakeFavoriteUiState(initialFavoriteSongs = FakeFavoritesData.songs)
        val candidate = FakeDiscoverData.todaySongs.first { !favorites.isFavorite(it.id) }
        fun projection() = MyMusicSummaryProjection(
            favoriteSongCount = favorites.favoriteSongs.size,
            recentSongCount = FakeRecentPlaybackData.songEntries.size,
            localTrackCount = 0,
            cloudUploadedCount = 0,
        )
        val before = projection()

        favorites.toggle(candidate)
        val after = projection()

        assertEquals(requireNotNull(before.favoriteSongCount) + 1, after.favoriteSongCount)
        assertEquals("${requireNotNull(after.favoriteSongCount)}首", after.entries.first().countLabel)
    }

    @Test
    fun fakeMyPlaylists_haveStableUniqueIdsAndUsefulCounts() {
        val playlists = FakePlaylistCatalog.personalPlaylists

        assertTrue(playlists.isNotEmpty())
        assertEquals(playlists.size, playlists.map { it.id }.distinct().size)
        assertTrue(playlists.all { (it.songCount ?: 0) > 0 })
        assertEquals(playlists.first(), FakePlaylistCatalog.playlist(playlists.first().id))
        assertNull(FakePlaylistCatalog.playlist("missing-playlist"))
    }
}
