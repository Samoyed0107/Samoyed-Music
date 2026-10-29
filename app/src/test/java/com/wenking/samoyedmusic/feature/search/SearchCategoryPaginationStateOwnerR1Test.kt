package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCategoryPaginationStateOwnerR1Test {
    @Test
    fun liteAlbums_useTwentyPerPage_andAppendWithoutClearingFirstPage() = runBlocking {
        val repository = AlbumPages()
        val owner = SearchAlbumStateOwner(repository, this)
        val operation = SearchSubmittedOperation("Q", KugouBackend.LITE, 1L)
        owner.ensureSubmittedOperation(operation)
        yield()

        val first = owner.state as SearchAlbumRemoteState.Content
        assertEquals(20, first.pagination.pageSize)
        owner.loadMoreSubmittedOperation(operation)
        owner.loadMoreSubmittedOperation(operation)
        yield()

        val complete = owner.state as SearchAlbumRemoteState.Content
        assertEquals(listOf(1, 2), repository.pages)
        assertEquals(25, complete.results.albums.size)
        assertEquals(25, complete.pagination.loadedCount)
        assertFalse(complete.pagination.hasMore)
    }

    @Test
    fun litePlaylists_appendDistinctZeroSpecialIdGids_asDisplayOnlyRows() = runBlocking {
        val repository = PlaylistPages()
        val owner = SearchPlaylistStateOwner(repository, this)
        val operation = SearchSubmittedOperation("Q", KugouBackend.LITE, 2L)
        owner.ensureSubmittedOperation(operation)
        yield()
        owner.loadMoreSubmittedOperation(operation)
        yield()

        val complete = owner.state as SearchPlaylistRemoteState.Content
        assertEquals(listOf(1, 2), repository.pages)
        assertEquals(32, complete.results.playlists.size)
        assertEquals(32, complete.routedResults!!.playlists.map { it.qualifiedRowKey }.distinct().size)
        val displayOnly = complete.results.playlists.filterNot(SearchPlaylistResult::detailActionEnabled)
        assertEquals(2, displayOnly.size)
        assertEquals(2, displayOnly.map { it.playlist.id }.distinct().size)
    }

    @Test
    fun standardVideos_appendWithoutLosingCanonicalVideoIdentity() = runBlocking {
        val repository = VideoPages()
        val owner = SearchVideoStateOwner(repository = repository, requestScope = this)
        val operation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 3L)
        owner.ensureSubmittedOperation(operation)
        yield()
        owner.loadMoreSubmittedOperation(operation)
        yield()

        val complete = owner.state as SearchVideoRemoteState.Content
        assertEquals(listOf(1, 2), repository.pages)
        assertEquals(32, complete.results.videos.size)
        assertEquals(32, complete.results.videos.map { it.video.id }.distinct().size)
        assertTrue(complete.results.videos.all { it.video.remoteRef.entityKind == RemoteCatalogEntityKind.Video })
        assertFalse(complete.pagination.hasMore)
    }

    private class AlbumPages : SearchAlbumRepository {
        val pages = mutableListOf<Int>()
        override suspend fun searchAlbums(query: String) = searchAlbums(query, 1)
        override suspend fun searchAlbums(query: String, page: Int): RemoteDataResult<SearchAlbumResults> {
            pages += page
            val ids = if (page == 1) 1..20 else 21..25
            return RemoteDataResult.Success(
                SearchAlbumResults(25, ids.map { SearchAlbumResult(it.toString(), "Album $it", null) }),
            )
        }
    }

    private class PlaylistPages : SearchPlaylistRepository {
        val pages = mutableListOf<Int>()
        override suspend fun searchPlaylists(query: String) = searchPlaylists(query, 1)
        override suspend fun searchPlaylists(query: String, page: Int): RemoteDataResult<SearchPlaylistResults> {
            pages += page
            val rows = if (page == 1) {
                (1..30).map { id -> playlist("lite-public-search-specialid:$id", true) }
            } else {
                listOf(
                    playlist("lite-public-search-gid:gid-a", false),
                    playlist("lite-public-search-gid:gid-b", false),
                )
            }
            return RemoteDataResult.Success(SearchPlaylistResults(32, rows))
        }

        private fun playlist(id: String, actionable: Boolean) = SearchPlaylistResult(
            playlist = PlaylistSummary(
                id = id,
                title = id,
                songCount = null,
                description = null,
                origin = PlaylistOrigin.RemoteCatalog,
                writeOwnership = PlaylistWriteOwnership.ReadOnly,
            ),
            creator = null,
            playCount = null,
            detailActionEnabled = actionable,
        )
    }

    private class VideoPages : SearchVideoRepository {
        val pages = mutableListOf<Int>()
        override suspend fun searchVideos(query: String) = searchVideos(query, 1)
        override suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> {
            pages += page
            val ids = if (page == 1) 1..30 else 31..32
            return RemoteDataResult.Success(
                SearchVideoResults(
                    32,
                    ids.map { id ->
                        SearchVideoResult(
                            Video(
                                RemoteCatalogRef(
                                    RemoteCatalogProvider.Kugou,
                                    RemoteCatalogEntityKind.Video,
                                    id.toString(),
                                ),
                                "Video $id",
                                null,
                            ),
                        )
                    },
                ),
            )
        }
    }
}
