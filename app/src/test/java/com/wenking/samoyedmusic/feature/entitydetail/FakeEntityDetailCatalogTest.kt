package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.groupLocalAlbums
import com.wenking.samoyedmusic.feature.localmusic.groupLocalArtists
import com.wenking.samoyedmusic.feature.localmusic.groupDownloadedAlbums
import com.wenking.samoyedmusic.feature.localmusic.groupDownloadedArtists
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.localmusic.defaultStage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadSection
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CollectionSortAvailability
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.localmusic.derivedLocalTracks
import com.wenking.samoyedmusic.feature.localmusic.localUnionSelectionPolicy
import com.wenking.samoyedmusic.feature.localmusic.localSelectionPlan
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.search.FakeSearchAlbumsData
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.*
import org.junit.Test

class FakeEntityDetailCatalogTest {
    @Test
    fun knownAndUnknownResolvers_areDeterministicAndSafe() {
        assertEquals("林岚", FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN)?.name)
        assertEquals("潮汐之间", FakeEntityDetailCatalog.album(FakeEntityDetailCatalog.ALBUM_TIDES)?.title)
        assertEquals("夜色漫游", FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL)?.title)
        assertNull(FakeEntityDetailCatalog.artist("missing"))
        assertNull(FakeEntityDetailCatalog.album(null))
        assertNull(FakeEntityDetailCatalog.video("missing"))
    }

    @Test
    fun artistAlbumAndVideoRelationships_resolveWithoutDuplicateLogicalIds() {
        val artist = requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        assertEquals(artist.albums.size, artist.albums.map { it.id }.distinct().size)
        assertTrue(artist.albums.all { FakeEntityDetailCatalog.album(it.id) != null })
        assertTrue(artist.videos.all { FakeEntityDetailCatalog.video(it.id) === it })
    }

    @Test
    fun localGrouping_preservesDeviceIdentityAcrossArtistAndAlbum() {
        val artist = requireNotNull(FakeEntityDetailCatalog.localArtist(FakeEntityDetailCatalog.LOCAL_ARTIST_JAY))
        val album = requireNotNull(FakeEntityDetailCatalog.localAlbum(FakeEntityDetailCatalog.LOCAL_ALBUM_NOVEMBER_CHOPIN))
        assertTrue(artist.tracks.all { it.artist == artist.artist })
        assertTrue(album.tracks.all { it.album == album.title })
        assertTrue(artist.tracks.any { it.id == "local-external-001" })
        assertTrue(album.tracks.any { it.id == "local-external-001" })
        assertNull(FakeEntityDetailCatalog.localArtist("missing"))
        assertNull(FakeEntityDetailCatalog.localAlbum("missing"))
    }

    @Test
    fun albumPlayAll_andSelectedSongUseCanonicalQueueIndex() {
        val album = requireNotNull(FakeEntityDetailCatalog.album(FakeEntityDetailCatalog.ALBUM_TIDES))
        val controller = FakePlayerController(emptyList())
        controller.playQueue(album.songs, 0)
        assertEquals(album.songs, controller.state.queue)
        assertEquals(0, controller.state.currentQueueIndex)
        controller.playQueue(album.songs, 3)
        assertEquals(album.songs[3], controller.state.currentSong)
        assertEquals(3, controller.state.currentQueueIndex)
        controller.togglePlayPause()
        assertFalse(controller.state.isPlaying)
    }

    @Test
    fun everyExposedMv_resolvesToItsOwnStableVideoIdentity() {
        val album = requireNotNull(FakeEntityDetailCatalog.album(FakeEntityDetailCatalog.ALBUM_TIDES))
        album.songs.filter(Song::hasFakeVideo).forEach { song ->
            val video = requireNotNull(FakeEntityDetailCatalog.videoForSong(song.id))
            assertEquals(song.title, video.title)
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }
        val local = requireNotNull(FakeEntityDetailCatalog.localArtist(FakeEntityDetailCatalog.LOCAL_ARTIST_JAY))
        local.tracks.filterIsInstance<LocalExternalTrack>().filter { it.kugouSongMapping != null }.forEach { track ->
            val video = requireNotNull(FakeEntityDetailCatalog.videoForSong(requireNotNull(track.kugouSongMapping).id))
            assertEquals(track.title, video.title)
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }
        val withoutVideo = requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
            .songs
            .first { !it.hasFakeVideo() }
        assertNull(FakeEntityDetailCatalog.videoForSong(withoutVideo.id))
        val unmappedLocal = FakeLocalDownloadData.localTracks.first { it.kugouSongMapping == null }
        assertNull(FakeEntityDetailCatalog.videoForSong(unmappedLocal.asPlaybackSong().id))
    }

    @Test
    fun everyLegitimateBrowseSourceIdResolvesOnCanonicalDetailCatalog() {
        assertTrue(FakeFavoritesData.artists.all { FakeEntityDetailCatalog.artist(it.id)?.id == it.id })
        assertTrue(FakeFavoritesData.albums.all { FakeEntityDetailCatalog.album(it.id)?.id == it.id })
        assertTrue(FakeFavoritesData.videos.all { FakeEntityDetailCatalog.video(it.id)?.id == it.id })
        assertTrue(FakeRecentPlaybackData.albumEntries.all { FakeEntityDetailCatalog.album(it.id)?.id == it.id })
        assertTrue(FakeRecentPlaybackData.videoEntries.all { FakeEntityDetailCatalog.video(it.id)?.id == it.id })
        assertTrue(FakeLocalDownloadData.downloadedVideos.all { FakeEntityDetailCatalog.video(it.id) === it })
        assertTrue(
            groupLocalArtists(FakeLocalDownloadData.localTracks)
                .all { FakeEntityDetailCatalog.localArtist(it.id)?.id == it.id },
        )
        assertTrue(
            groupLocalAlbums(FakeLocalDownloadData.localTracks)
                .all { FakeEntityDetailCatalog.localAlbum(it.id)?.id == it.id },
        )
    }

    @Test
    fun everyAlbumSummaryCountMatchesCanonicalDetailMembership() {
        FakeFavoritesData.albums.forEach { album ->
            album.songCount?.let { count ->
                assertEquals(count, requireNotNull(FakeEntityDetailCatalog.album(album.id)).songs.size)
            }
        }
        FakeRecentPlaybackData.albumEntries.forEach { album ->
            assertEquals(album.songCount, requireNotNull(FakeEntityDetailCatalog.album(album.id)).songs.size)
        }
        FakeSearchAlbumsData.resolve("where i stand").albums.forEach { album ->
            assertEquals(album.songCount, requireNotNull(FakeEntityDetailCatalog.album(album.id)).songs.size)
        }
    }

    @Test
    fun localAndDownloadArtistScreenModelsConstructWithAlbumParity() {
        groupLocalArtists(FakeLocalDownloadData.localTracks).forEach { collection ->
            val artistDetail = requireNotNull(FakeEntityDetailCatalog.localArtist(collection.id, FakeLocalDownloadData.localTracks))
            val artistModel = localArtistScreenModel(artistDetail)
            assertEquals(collection.artist, artistModel.title)
            assertEquals(collection.songCount, artistModel.tracks.size)
            assertEquals(SongActionContext.LocalArtist, artistModel.songActionContext)
            assertTrue(artistModel.showSearch)
            assertEquals(artistModel.tracks.map { it.id }.distinct(), artistModel.tracks.map { it.id })
        }

        val downloads = defaultStage1DownloadLibraryState().downloadedTracks
        groupDownloadedArtists(downloads).forEach { collection ->
            val artistDetail = requireNotNull(FakeEntityDetailCatalog.downloadArtist(collection.id, downloads))
            val artistModel = localArtistScreenModel(artistDetail)
            assertEquals(LocalDownloadSection.Downloaded, artistDetail.section)
            assertEquals(collection.songCount, artistModel.tracks.size)
            assertEquals(SongActionContext.DownloadCollection, artistModel.songActionContext)
            assertTrue(artistModel.showSearch)
        }

        groupDownloadedAlbums(downloads).forEach { collection ->
            val albumDetail = requireNotNull(FakeEntityDetailCatalog.downloadAlbum(collection.id, downloads))
            val albumModel = localAlbumScreenModel(albumDetail)
            assertEquals(collection.songCount, albumModel.tracks.size)
            assertEquals(SongActionContext.DownloadCollection, albumModel.songActionContext)
            assertTrue(albumModel.showSearch)
            assertTrue(albumModel.heroArtwork)
        }
    }

    @Test
    fun allGroupedDetailsUseCanonicalToolbarAndSourceCorrectSelectionPolicies() {
        assertEquals(listOf("搜索", "排序", "管理"), canonicalGroupedDetailToolbarLabels)

        val downloads = defaultStage1DownloadLibraryState().downloadedTracks
        val local = derivedLocalTracks(FakeLocalDownloadData.localTracks, downloads)
        val localArtist = requireNotNull(
            FakeEntityDetailCatalog.localArtist(groupLocalArtists(local).first().id, local),
        )
        val localAlbum = requireNotNull(
            FakeEntityDetailCatalog.localAlbum(groupLocalAlbums(local).first().id, local),
        )
        val downloadArtist = requireNotNull(
            FakeEntityDetailCatalog.downloadArtist(groupDownloadedArtists(downloads).first().id, downloads),
        )
        val downloadAlbum = requireNotNull(
            FakeEntityDetailCatalog.downloadAlbum(groupDownloadedAlbums(downloads).first().id, downloads),
        )
        listOf(
            localArtistScreenModel(localArtist),
            localAlbumScreenModel(localAlbum),
            localArtistScreenModel(downloadArtist),
            localAlbumScreenModel(downloadAlbum),
        ).forEach { model -> assertTrue(model.showSearch) }

        val expectedDownloadActions = listOf(
            CollectionSelectionActionId.Play,
            CollectionSelectionActionId.PlayNext,
            CollectionSelectionActionId.AddTo,
            CollectionSelectionActionId.DeleteDownload,
        )
        assertEquals(
            CollectionSelectionPolicies.download,
            groupedDetailSelectionPolicy(LocalDownloadSection.Downloaded, downloadArtist.tracks),
        )
        assertEquals(
            expectedDownloadActions,
            groupedDetailSelectionPolicy(LocalDownloadSection.Downloaded, downloadAlbum.tracks).actions.map { it.id },
        )

        val external = local.filterIsInstance<LocalExternalTrack>().first()
        val managed = local.filterIsInstance<com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack>().first()
        val externalActions =
            localUnionSelectionPolicy(localSelectionPlan(listOf<LocalDownloadTrack>(external))).actions.map { it.id }
        assertTrue(CollectionSelectionActionId.Play in externalActions)
        assertTrue(CollectionSelectionActionId.PlayNext in externalActions)
        assertFalse(CollectionSelectionActionId.RemoveLocal in externalActions)
        assertTrue(
            CollectionSelectionActionId.DeleteDownload in
                localUnionSelectionPolicy(localSelectionPlan(listOf<LocalDownloadTrack>(managed))).actions.map { it.id },
        )
        val mixedActions = localUnionSelectionPolicy(
            localSelectionPlan(listOf<LocalDownloadTrack>(external, managed)),
        ).actions.map { it.id }
        assertFalse(CollectionSelectionActionId.RemoveLocal in mixedActions)
        assertFalse(CollectionSelectionActionId.DeleteDownload in mixedActions)
    }

    @Test
    fun groupedArtistAndAlbumSortSpecsMatchTheirSourceSpecificFrozenMatrices() {
        val expected = mapOf(
            (LocalDownloadSection.Local to LocalGroupedDetailKind.Artist) to
                listOf("添加时间", "歌曲名", "播放次数", "自定义排序"),
            (LocalDownloadSection.Downloaded to LocalGroupedDetailKind.Artist) to
                listOf("下载时间", "歌曲名", "播放次数", "自定义排序"),
            (LocalDownloadSection.Local to LocalGroupedDetailKind.Album) to
                listOf("添加时间", "歌曲名", "歌手名", "播放次数", "自定义排序"),
            (LocalDownloadSection.Downloaded to LocalGroupedDetailKind.Album) to
                listOf("下载时间", "歌曲名", "歌手名", "播放次数", "自定义排序"),
        )

        expected.forEach { (surface, labels) ->
            val spec = groupedDetailSortSpec(surface.first, surface.second)
            assertEquals(labels, spec.options.map { it.label })
            assertFalse(spec.options.any { "A-Z" in it.label || "Z-A" in it.label })
            assertEquals(CollectionSortAvailability.FutureUnavailable, spec.options.last().availability)
        }
    }

    @Test
    fun everyFakeVideoOwnsCanonicalQualityCapabilityAcrossEntrySources() {
        assertTrue(FakeEntityDetailCatalog.allVideos().isNotEmpty())
        FakeEntityDetailCatalog.allVideos().forEach { video ->
            assertTrue(video.id, video.availableQualities.isNotEmpty())
            assertEquals(video.availableQualities.distinct(), video.availableQualities)
            assertTrue(video.defaultQuality in video.availableQualities)
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }
        FakeFavoritesData.videos.forEach { video ->
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }
        FakeRecentPlaybackData.videoEntries.forEach { video ->
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }

        val favoriteSongVideo = requireNotNull(FakeEntityDetailCatalog.videoForSong(FakeFavoritesData.songs.first().id))
        assertSame(FakeFavoritesData.videos.first(), favoriteSongVideo)
        assertEquals(FakeFavoritesData.videos.first().availableQualities, favoriteSongVideo.availableQualities)

        val recentSongVideo = requireNotNull(
            FakeEntityDetailCatalog.videoForSong(FakeRecentPlaybackData.songEntries.first().song.id),
        )
        assertSame(FakeRecentPlaybackData.videoEntries.first(), recentSongVideo)
        assertEquals(FakeRecentPlaybackData.videoEntries.first().availableQualities, recentSongVideo.availableQualities)
    }

    @Test
    fun everyCurrentFakeLocalGroupUsesRouteSafeIdentityAndResolvesThroughItsDestination() {
        val artists = groupLocalArtists(FakeLocalDownloadData.localTracks)
        assertEquals(setOf("DOU DOU", "华晨宇", "周杰伦", "未知歌手"), artists.mapTo(linkedSetOf()) { it.artist })
        artists.forEach { collection ->
            assertTrue(collection.id.matches(Regex("[A-Za-z0-9._~-]+")))
            val route = AppDestination.LocalArtistSongs.routeFor(collection.id)
            val argument = requireNotNull(AppDestination.LocalArtistSongs.artistIdFromRoute(route))
            val detail = requireNotNull(FakeEntityDetailCatalog.localArtist(argument, FakeLocalDownloadData.localTracks))
            assertEquals(collection.id, detail.id)
            assertEquals(collection.artist, detail.artist)
            assertEquals(collection.songCount, detail.tracks.size)
        }

        groupLocalAlbums(FakeLocalDownloadData.localTracks).forEach { collection ->
            assertTrue(collection.id.matches(Regex("[A-Za-z0-9._~-]+")))
            val route = AppDestination.LocalAlbumSongs.routeFor(collection.id)
            val argument = requireNotNull(AppDestination.LocalAlbumSongs.albumIdFromRoute(route))
            val detail = requireNotNull(FakeEntityDetailCatalog.localAlbum(argument, FakeLocalDownloadData.localTracks))
            assertEquals(collection.id, detail.id)
            assertEquals(collection.album, detail.title)
            assertEquals(collection.songCount, detail.tracks.size)
        }
    }
}
