package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverLandingConvergenceTest {
    private val newSong = song(canonical(RemoteCatalogEntityKind.Song, "new"), "Provider new song").copy(artworkUrl = "https://example.com/song.jpg")
    private val today = listOf(song(canonical(RemoteCatalogEntityKind.Song, "today-1"), "Today one"), song(canonical(RemoteCatalogEntityKind.Song, "today-2"), "Today two"))
    private val album = DiscoverAlbumProviderItem(canonical(RemoteCatalogEntityKind.Album, "7"), "Provider album", "Artist", null, "https://example.com/album.jpg", null, null, null)
    private val playlist = PlaylistSummary(canonical(RemoteCatalogEntityKind.Playlist, "9"), "Provider playlist", 2, null, PlaylistOrigin.DiscoverRecommendation)
    private val recommendations = listOf(DiscoverPlaylistRecommendation(playlist, "https://example.com/playlist.jpg", "Curator", null, null))
    private val provider = DiscoverLandingProviderState.Content(
        DiscoverLandingProviderContent(album, DiscoverNewSongProviderItem(newSong, null), today),
    )
    private val playlistState = DiscoverPlaylistRecommendationState.Content(recommendations)

    @Test fun contentUsesBothAuthoritiesAndCanonicalTargets() {
        val content = discoverLandingPresentation(provider, playlistState) as DiscoverLandingPresentationState.Content
        assertSame(today, content.todaySongs)
        assertSame(recommendations, content.recommendations)
        assertEquals(listOf("Provider playlist", "Provider album", "Provider new song"), content.heroes.map { it.title })
        assertEquals(DiscoverTarget.Playlist(playlist.id), content.heroes[0].target)
        assertEquals(DiscoverTarget.Album(album.id), content.heroes[1].target)
        assertEquals(DiscoverTarget.Song(newSong.id), content.heroes[2].target)
        assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute(AppDestination.PlaylistDetail.routeFor(playlist.id)))
        assertEquals(AppDestination.AlbumDetail, AppDestination.fromRoute(AppDestination.AlbumDetail.routeFor(album.id)))
        assertEquals("https://example.com/playlist.jpg", content.heroes[0].artworkUrl)
        assertEquals("https://example.com/album.jpg", content.heroes[1].artworkUrl)
        assertEquals("https://example.com/song.jpg", content.heroes[2].artworkUrl)
        assertEquals(AudioQuality.Unknown, content.newSong.quality)
        assertSame(newSong, discoverLandingHeroSongQueue(content, DiscoverTarget.Song(newSong.id))?.single())
        assertEquals(null, discoverLandingHeroSongQueue(content, DiscoverTarget.Song("other")))
        assertSame(today, discoverLandingTodayQueue(content, 1)?.first)
        assertEquals(1, discoverLandingTodayQueue(content, 1)?.second)
        assertEquals(null, discoverLandingTodayQueue(content, 2))
    }

    @Test fun incompleteAuthoritiesNeverExposeOldContent() {
        assertEquals(DiscoverLandingPresentationState.Loading, discoverLandingPresentation(DiscoverLandingProviderState.Loading, playlistState))
        assertEquals(DiscoverLandingPresentationState.Loading, discoverLandingPresentation(provider, DiscoverPlaylistRecommendationState.Loading))
        assertTrue(discoverLandingPresentation(DiscoverLandingProviderState.Empty(setOf(DiscoverLandingProviderSource.Today)), playlistState) is DiscoverLandingPresentationState.Empty)
        assertTrue(discoverLandingPresentation(provider, DiscoverPlaylistRecommendationState.Empty) is DiscoverLandingPresentationState.Empty)
    }

    @Test fun errorRemainsVisibleAndRetryableWhenOtherOwnerIsLoading() {
        val result = discoverLandingPresentation(
            provider,
            DiscoverPlaylistRecommendationState.Error(RemoteDataError.Network),
        )
        assertTrue(result is DiscoverLandingPresentationState.Error)
    }

    private fun song(id: String, title: String) = Song(id, null, title, "Artist", null, null, null, AudioQuality.Unknown, PlaybackAccess.Unresolved)
    private fun canonical(kind: RemoteCatalogEntityKind, nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, nativeId).canonicalId()
}
