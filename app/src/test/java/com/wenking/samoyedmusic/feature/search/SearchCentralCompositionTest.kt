package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRouter
import com.wenking.samoyedmusic.data.remote.kugou.KugouEndpointFamily
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteUnavailableReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCentralCompositionTest {
    @Test
    fun allCentralCategoriesResolveDistinctBackendQualifiedProfiles() {
        val router = KugouCapabilityRouter(KugouRepositoryRegistry())
        val cases = listOf(
            Triple(KugouCapability.SEARCH_VIDEOS, KugouBackend.LITE, KugouEndpointFamily.SEARCH_VIDEOS),
            Triple(KugouCapability.SEARCH_ALBUMS, KugouBackend.LITE, KugouEndpointFamily.SEARCH_ALBUMS),
            Triple(KugouCapability.SEARCH_PUBLIC_PLAYLISTS, KugouBackend.LITE, KugouEndpointFamily.SEARCH_PUBLIC_PLAYLISTS),
            Triple(KugouCapability.SEARCH_VIDEOS, KugouBackend.STANDARD, KugouEndpointFamily.SEARCH_VIDEOS),
            Triple(KugouCapability.SEARCH_ALBUMS, KugouBackend.STANDARD, KugouEndpointFamily.SEARCH_ALBUMS),
            Triple(KugouCapability.SEARCH_PUBLIC_PLAYLISTS, KugouBackend.STANDARD, KugouEndpointFamily.SEARCH_PUBLIC_PLAYLISTS),
        )

        cases.forEach { (capability, backend, family) ->
            val route = router.route(capability, backend) as KugouRouteOutcome.Ready
            assertEquals(backend, route.binding.requestedBackend)
            assertEquals(backend, route.binding.actualBackend)
            assertEquals(family, route.binding.profileId.endpointFamily)
            assertEquals(backend, route.binding.profileId.backend)
        }
    }

    @Test
    fun selectedLiteFailuresNeverDispatchStandardCategoryRepositories() = runBlocking {
        var standardVideoCalls = 0
        var liteVideoCalls = 0
        var standardAlbumCalls = 0
        var liteAlbumCalls = 0
        var standardPlaylistCalls = 0
        var litePlaylistCalls = 0
        val registry = KugouRepositoryRegistry(
            standardVideoSearchRepository = SearchVideoRepository {
                standardVideoCalls += 1
                RemoteDataResult.Success(SearchVideoResults.Empty)
            },
            liteVideoSearchRepository = SearchVideoRepository {
                liteVideoCalls += 1
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
            standardAlbumSearchRepository = SearchAlbumRepository {
                standardAlbumCalls += 1
                RemoteDataResult.Success(SearchAlbumResults.Empty)
            },
            liteAlbumSearchRepository = SearchAlbumRepository {
                liteAlbumCalls += 1
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
            standardPlaylistSearchRepository = SearchPlaylistRepository {
                standardPlaylistCalls += 1
                RemoteDataResult.Success(SearchPlaylistResults.Empty)
            },
            litePlaylistSearchRepository = SearchPlaylistRepository {
                litePlaylistCalls += 1
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
        )

        val video = SearchVideosPort(registry).search("Q", KugouBackend.LITE) as SearchCategoryPortResult.Routed
        val album = SearchAlbumsPort(registry).search("Q", KugouBackend.LITE) as SearchCategoryPortResult.Routed
        val playlist = SearchPlaylistsPort(registry).search("Q", KugouBackend.LITE) as SearchCategoryPortResult.Routed

        listOf(video, album, playlist).forEach { routed ->
            assertEquals(KugouBackend.LITE, routed.binding.actualBackend)
            assertEquals(RemoteDataResult.Failure(RemoteDataError.Network), routed.result)
        }
        assertEquals(0, standardVideoCalls)
        assertEquals(0, standardAlbumCalls)
        assertEquals(0, standardPlaylistCalls)
        assertEquals(1, liteVideoCalls)
        assertEquals(1, liteAlbumCalls)
        assertEquals(1, litePlaylistCalls)
    }

    @Test
    fun missingSelectedCategoryAdapterIsTruthfulUnavailableNotFallback() = runBlocking {
        var standardCalls = 0
        val registry = KugouRepositoryRegistry(
            standardAlbumSearchRepository = SearchAlbumRepository {
                standardCalls += 1
                RemoteDataResult.Success(SearchAlbumResults.Empty)
            },
            liteAlbumSearchRepository = null,
        )

        val result = SearchAlbumsPort(registry).search("Q", KugouBackend.LITE)
        assertTrue(result is SearchCategoryPortResult.Unavailable)
        val unavailable = (result as SearchCategoryPortResult.Unavailable).route
        assertEquals(KugouBackend.LITE, unavailable.selectedBackend)
        assertEquals(KugouRouteUnavailableReason.RUNTIME_UNAVAILABLE, unavailable.reason)
        assertEquals(0, standardCalls)
    }

    @Test
    fun liteRowsRetainBackendCategoryNativeRoleAndStableQualifiedKey() {
        val router = KugouCapabilityRouter(KugouRepositoryRegistry())
        val videoBinding = (router.route(KugouCapability.SEARCH_VIDEOS, KugouBackend.LITE) as KugouRouteOutcome.Ready).binding
        val albumBinding = (router.route(KugouCapability.SEARCH_ALBUMS, KugouBackend.LITE) as KugouRouteOutcome.Ready).binding
        val playlistBinding = (router.route(KugouCapability.SEARCH_PUBLIC_PLAYLISTS, KugouBackend.LITE) as KugouRouteOutcome.Ready).binding

        val video = qualifySearchVideoResults(
            SearchVideoResults(
                1,
                listOf(
                    SearchVideoResult(
                        Video(
                            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "117613"),
                            "MV",
                            1_000L,
                        ),
                    ),
                ),
            ),
            videoBinding,
        ).videos.single()
        val album = qualifySearchAlbumResults(
            SearchAlbumResults(1, listOf(SearchAlbumResult("960399", "Album", "Artist"))),
            albumBinding,
        ).albums.single()
        val playlist = qualifySearchPlaylistResults(
            SearchPlaylistResults(
                1,
                listOf(
                    SearchPlaylistResult(
                        PlaylistSummary(
                            id = "lite-public-search-specialid:6409645",
                            title = "Public",
                            songCount = 12,
                            description = null,
                            origin = PlaylistOrigin.SearchResults,
                            writeOwnership = PlaylistWriteOwnership.ReadOnly,
                        ),
                        creator = null,
                        playCount = 42L,
                    ),
                ),
            ),
            playlistBinding,
        ).playlists.single()

        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), video.remoteBinding.provenance)
        assertEquals(KugouNativeIdentityRole.VIDEO_ID, video.remoteBinding.nativeIdentity.role)
        assertEquals("117613", video.remoteBinding.nativeIdentity.value)
        assertTrue(video.qualifiedRowKey.contains("|LITE|Videos|VIDEO_ID|117613|SEARCH_VIDEOS|"))

        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), album.remoteBinding.provenance)
        assertEquals(KugouNativeIdentityRole.ALBUM_ID, album.remoteBinding.nativeIdentity.role)
        assertEquals("960399", album.remoteBinding.nativeIdentity.value)
        assertTrue(album.qualifiedRowKey.contains("|LITE|Albums|ALBUM_ID|960399|SEARCH_ALBUMS|"))

        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), playlist.remoteBinding.provenance)
        assertEquals(KugouNativeIdentityRole.PLAYLIST_ID, playlist.remoteBinding.nativeIdentity.role)
        assertEquals("6409645", playlist.remoteBinding.nativeIdentity.value)
        assertTrue(playlist.qualifiedRowKey.contains("|LITE|Playlists|PLAYLIST_ID|6409645|SEARCH_PUBLIC_PLAYLISTS|"))
    }

    @Test
    fun albumAndPlaylistDuplicateNativeRowsCannotReachLazyIdentity() {
        assertTrue(
            runCatching {
                SearchAlbumResults(
                    2,
                    listOf(
                        SearchAlbumResult("7", "First", null),
                        SearchAlbumResult("7", "Conflicting", "Other"),
                    ),
                )
            }.isFailure,
        )
        val first = SearchPlaylistResult(
            PlaylistSummary("lite-public-search-specialid:8", "First", null, null, PlaylistOrigin.SearchResults, PlaylistWriteOwnership.ReadOnly),
            null,
            null,
        )
        val second = first.copy(playlist = first.playlist.copy(title = "Conflicting"))
        assertTrue(runCatching { SearchPlaylistResults(2, listOf(first, second)) }.isFailure)
    }

    @Test
    fun sameQueryCrossBackendAndRevisionLateCompletionCannotOverwriteNewOperation() = runBlocking {
        val first = CompletableDeferred<RemoteDataResult<SearchAlbumResults>>()
        val second = CompletableDeferred<RemoteDataResult<SearchAlbumResults>>()
        var requestIndex = 0
        val repository = SearchAlbumRepository {
            requestIndex += 1
            if (requestIndex == 1) first.await() else second.await()
        }
        val owner = SearchAlbumStateOwner(repository = repository, requestScope = this)
        val lite = SearchSubmittedOperation("Q", KugouBackend.LITE, 7L)
        val standard = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 8L)

        owner.ensureSubmittedOperation(lite)
        yield()
        owner.ensureSubmittedOperation(standard)
        yield()

        val canonicalStandardId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "2",
        ).canonicalId()
        second.complete(
            RemoteDataResult.Success(
                SearchAlbumResults(1, listOf(SearchAlbumResult(canonicalStandardId, "new", null))),
            ),
        )
        yield()
        first.complete(
            RemoteDataResult.Success(
                SearchAlbumResults(1, listOf(SearchAlbumResult("1", "stale", null))),
            ),
        )
        yield()

        val content = owner.state as SearchAlbumRemoteState.Content
        assertEquals("new", content.results.albums.single().title)
        assertEquals(standard, content.requestIdentity?.submittedOperation)
        assertEquals(KugouBackend.STANDARD, content.requestIdentity?.routeBinding?.actualBackend)
    }
}
