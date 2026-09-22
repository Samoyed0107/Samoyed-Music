package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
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
import org.junit.Assert.assertNull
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
        assertEquals(initial.title, state.favoriteVideos.first { it.id == initial.id }.title)
        assertEquals(initial.artist, state.favoriteVideos.first { it.id == initial.id }.artistDisplayName)
        assertEquals(initial.durationMs, state.favoriteVideos.first { it.id == initial.id }.durationMs)
        assertEquals(initial.artworkIdentity, state.favoriteVideos.first { it.id == initial.id }.artworkIdentity)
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
    fun canonicalVideoFavorite_isBidirectionalAndProjectsTruthfulMetadata() {
        val state = FakeFavoriteUiState()
        val video = canonicalVideo(
            nativeId = "favorite-canonical-1",
            title = "Canonical MV",
            durationMs = 184_000L,
            artists = listOf("Canonical Artist"),
        )

        assertFalse(state.isVideoFavorite(video))

        state.toggleVideo(video)

        assertTrue(state.isVideoFavorite(video))
        assertEquals(video.id, state.favoriteVideos.first().id)
        assertEquals("Canonical MV", state.favoriteVideos.first().title)
        assertEquals("Canonical Artist", state.favoriteVideos.first().artistDisplayName)
        assertEquals(184_000L, state.favoriteVideos.first().durationMs)
        assertNull(state.favoriteVideos.first().artworkIdentity)

        state.toggleVideo(video)
        assertFalse(state.isVideoFavorite(video))
        assertFalse(state.favoriteVideoIds.contains(video.id))
    }

    @Test
    fun canonicalVideoFavorite_sameRemoteRefSharesOneMembershipAndCatalogRecord() {
        val state = FakeFavoriteUiState()
        val ref = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "favorite-same-ref",
        )
        val first = Video(ref, "First title", 120_000L, artistDisplayNames = listOf("First artist"))
        val second = Video(ref, "Second title", 121_000L, artistDisplayNames = listOf("Second artist"))

        state.toggleVideo(first)

        assertTrue(state.isVideoFavorite(second))
        assertEquals(1, state.favoriteVideos.count { it.id == ref.canonicalId() })
        assertEquals(1, state.videoCatalog.keys.count { it == ref.canonicalId() })

        state.toggleVideo(second)
        assertFalse(state.isVideoFavorite(first))

        state.toggleVideo(second)
        assertTrue(state.isVideoFavorite(first))
        assertEquals(1, state.favoriteVideos.count { it.id == ref.canonicalId() })
        assertEquals("Second title", state.videoCatalog.getValue(ref.canonicalId()).title)
    }

    @Test
    fun canonicalVideoFavorite_differentRefsRemainIndependentEvenWithSameTitle() {
        val state = FakeFavoriteUiState()
        val first = canonicalVideo("favorite-independent-1", "Same title", 100_000L)
        val second = canonicalVideo("favorite-independent-2", "Same title", 100_000L)

        state.toggleVideo(first)
        state.toggleVideo(second)

        assertTrue(state.isVideoFavorite(first))
        assertTrue(state.isVideoFavorite(second))
        assertEquals(setOf(first.id, second.id), state.favoriteVideos.mapTo(linkedSetOf()) { it.id })
    }

    @Test
    fun canonicalVideoFavorite_doesNotFabricateMissingMetadata() {
        val state = FakeFavoriteUiState()
        val video = canonicalVideo(
            nativeId = "favorite-minimal-metadata",
            title = "Minimal MV",
            durationMs = null,
        )

        state.toggleVideo(video)

        val record = state.videoCatalog.getValue(video.remoteRef.canonicalId())
        assertEquals(video.remoteRef.canonicalId(), record.id)
        assertEquals("Minimal MV", record.title)
        assertNull(record.artistDisplayName)
        assertNull(record.durationMs)
        assertNull(record.artworkIdentity)
    }

    @Test
    fun legacyAndCanonicalVideoTogglesShareExactlyOneMembershipAndCatalog() {
        val state = favoriteState()
        val legacy = FakeFavoritesData.videos.first()
        val canonical = canonicalVideo("favorite-single-authority", "Remote MV", 90_000L)

        state.toggleVideo(legacy)
        state.toggleVideo(canonical)

        assertFalse(legacy.id in state.favoriteVideoIds)
        assertTrue(canonical.id in state.favoriteVideoIds)
        assertEquals(state.favoriteVideoIds, state.favoriteVideos.mapTo(linkedSetOf()) { it.id })
        assertEquals(state.favoriteVideoIds, state.videoCatalog.keys.filterTo(linkedSetOf()) { it in state.favoriteVideoIds })

        state.toggleVideo(legacy)
        assertTrue(legacy.id in state.favoriteVideoIds)
        assertTrue(canonical.id in state.favoriteVideoIds)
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

    private fun canonicalVideo(
        nativeId: String,
        title: String,
        durationMs: Long?,
        artists: List<String> = emptyList(),
    ) = Video(
        remoteRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            nativeId,
        ),
        title = title,
        durationMs = durationMs,
        artistDisplayNames = artists,
    )
}
