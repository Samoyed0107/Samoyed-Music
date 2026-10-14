package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.search.remote.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LitePlaylistDetailRoutingTest {
    @Test fun acceptedSearch4IdentityReachesLiteRouteAndNeverStandard() = runBlocking {
        val body = """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"specialid":6409645,"specialname":"原始歌单","srid":"0","gid":"collection_3_2132029040_287_0"}]}}"""
        val parsed = KugouLitePlaylistSearchResponseParser().parse(body) as RemoteDataResult.Success
        val result = KugouLitePlaylistSearchAdapter().map(parsed.value).playlists.single()
        assertEquals("lite-public-search-specialid:6409645", result.playlist.id)
        val authority = resolvePlaylistRouteAuthority(result.playlist.id, defaultStage1PlaylistLibraryState(), null)
        assertNotEquals(PlaylistRouteAuthority.Missing, authority)
        assertEquals(PlaylistDetailRouteSource.Remote(result.playlist.id),
            resolvePlaylistDetailRouteSource(result.playlist.id, defaultStage1PlaylistLibraryState()))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Unknown("LITE_PLAYLIST_OWNED_RUNTIME_UNAVAILABLE")),
            defaultRemotePlaylistRepository().loadPlaylist(result.playlist.id))
    }

    @Test fun malformedLiteIdsDoNotReachStandardOrFakeRoutes() {
        for (id in listOf("0", "-1", "01", "2147483648", "collection_3_1_1_0")) {
            assertEquals(PlaylistRouteAuthority.Missing,
                resolvePlaylistRouteAuthority("lite-public-search-specialid:$id", defaultStage1PlaylistLibraryState(), null))
        }
    }
}
