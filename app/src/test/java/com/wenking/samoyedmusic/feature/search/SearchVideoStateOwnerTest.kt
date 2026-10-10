package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideoStateOwnerTest {
    @Test
    fun videoStateIsTruthfulAcrossLoadingContentEmptyErrorAndRetry() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val repository = RecordingRepository { query ->
            when (query) {
                "A" -> pending.await()
                "empty" -> RemoteDataResult.Success(SearchVideoResults.Empty)
                else -> if (queries.count { it == query } == 1) RemoteDataResult.Failure(RemoteDataError.Network)
                else RemoteDataResult.Success(results(query))
            }
        }
        val owner = owner(repository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        assertEquals(SearchVideoRemoteState.Loading("A"), owner.state)
        pending.complete(RemoteDataResult.Success(results("A")))
        yield()
        assertTrue(owner.state is SearchVideoRemoteState.Content)

        owner.acceptSubmittedQuery("empty")
        owner.ensureSubmittedQuery("empty")
        yield()
        assertEquals(SearchVideoRemoteState.Empty("empty"), owner.state)

        owner.acceptSubmittedQuery("retry")
        owner.ensureSubmittedQuery("retry")
        yield()
        assertEquals(SearchVideoRemoteState.Error("retry", RemoteDataError.Network), owner.state)
        owner.retrySubmittedQuery("retry")
        yield()
        assertTrue(owner.state is SearchVideoRemoteState.Content)
    }

    @Test
    fun staleOlderQueryCannotOverwriteNewerAcceptedQuery() = runBlocking {
        val pendingA = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val pendingB = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val repository = RecordingRepository { query ->
            when (query) {
                "A" -> pendingA.await()
                "B" -> pendingB.await()
                else -> error("unexpected query")
            }
        }
        val owner = owner(repository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        owner.acceptSubmittedQuery("B")
        owner.ensureSubmittedQuery("B")
        yield()

        pendingB.complete(RemoteDataResult.Success(results("B")))
        yield()
        assertEquals("B", (owner.state as SearchVideoRemoteState.Content).query)

        pendingA.complete(RemoteDataResult.Success(results("A")))
        yield()
        val finalState = owner.state as SearchVideoRemoteState.Content
        assertEquals("B", finalState.query)
        assertEquals("B", finalState.results.videos.single().video.title)
    }

    @Test
    fun exactRelationArtworkEnrichesMatchingRowsInOneDedupedBatchWithoutChangingVideoIdentity() = runBlocking {
        val songA = song("song-a")
        val songB = song("song-b")
        val videoA = video("video-a", "A")
        val videoB = video("video-b", "B")
        val searchResults = SearchVideoResults(
            totalCount = 3,
            videos = listOf(
                SearchVideoResult(videoA, relatedSongRef = songA),
                SearchVideoResult(videoB, relatedSongRef = songB),
                SearchVideoResult(video("video-c", "C"), relatedSongRef = songA),
            ),
        )
        val relationA = SongVideoRelation(songA, videoA.remoteRef, providerOrder = 0)
        val relationB = SongVideoRelation(songB, videoB.remoteRef, providerOrder = 0)
        val relationRepository = RecordingRelationRepository {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(songA to listOf(relationA), songB to listOf(relationB)),
                    renditionsByVideo = emptyMap(),
                    rawArtworkByRelation = mapOf(
                        relationA.identity to "http://imge.kugou.com/stdmusic/{size}/a.jpg",
                        relationB.identity to "https://imge.kugou.com/stdmusic/{size}/b.jpg",
                    ),
                ),
            )
        }
        val owner = owner(
            repository = RecordingRepository { RemoteDataResult.Success(searchResults) },
            relationRepository = relationRepository,
        )

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()

        val enriched = (owner.state as SearchVideoRemoteState.Content).results.videos
        assertEquals(listOf(listOf(songA, songB)), relationRepository.requests)
        assertEquals("https://imge.kugou.com/stdmusic/400/a.jpg", enriched[0].relationArtworkUrl)
        assertEquals("https://imge.kugou.com/stdmusic/400/b.jpg", enriched[1].relationArtworkUrl)
        assertEquals(null, enriched[2].relationArtworkUrl)
        assertEquals(videoA.remoteRef, enriched[0].video.remoteRef)
        assertEquals(videoA.id, enriched[0].video.id)
        assertTrue(enriched[0].video === videoA)
    }

    @Test
    fun wrongVideoMissingSongAndInvalidArtworkNeverBorrowRelationArtwork() = runBlocking {
        val songA = song("song-a")
        val wanted = video("wanted", "Wanted")
        val wrong = video("wrong", "Wrong")
        val invalid = video("invalid", "Invalid")
        val wrongRelation = SongVideoRelation(songA, wrong.remoteRef, providerOrder = 0)
        val invalidRelation = SongVideoRelation(songA, invalid.remoteRef, providerOrder = 1)
        val searchResults = SearchVideoResults(
            totalCount = 3,
            videos = listOf(
                SearchVideoResult(wanted, relatedSongRef = songA),
                SearchVideoResult(invalid, relatedSongRef = songA),
                SearchVideoResult(video("no-song", "No Song"), relatedSongRef = null),
            ),
        )
        val relationRepository = RecordingRelationRepository {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(songA to listOf(wrongRelation, invalidRelation)),
                    renditionsByVideo = emptyMap(),
                    rawArtworkByRelation = mapOf(
                        wrongRelation.identity to "https://imge.kugou.com/stdmusic/{size}/wrong.jpg",
                        invalidRelation.identity to "cover.jpg",
                    ),
                ),
            )
        }
        val owner = owner(
            repository = RecordingRepository { RemoteDataResult.Success(searchResults) },
            relationRepository = relationRepository,
        )

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()

        val enriched = (owner.state as SearchVideoRemoteState.Content).results.videos
        assertEquals(listOf(listOf(songA)), relationRepository.requests)
        assertTrue(enriched.all { it.relationArtworkUrl == null })
    }

    @Test
    fun allMissingRelatedSongRefsSkipRelationRepositoryEntirely() = runBlocking {
        val searchResults = SearchVideoResults(
            totalCount = 2,
            videos = listOf(
                SearchVideoResult(video("a", "A")),
                SearchVideoResult(video("b", "B")),
            ),
        )
        val relationRepository = RecordingRelationRepository { error("relation request must not run") }
        val owner = owner(
            repository = RecordingRepository { RemoteDataResult.Success(searchResults) },
            relationRepository = relationRepository,
        )

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()

        assertTrue(owner.state is SearchVideoRemoteState.Content)
        assertTrue(relationRepository.requests.isEmpty())
    }

    @Test
    fun relationFailureLeavesSuccessfulSearchContentVisible() = runBlocking {
        val songA = song("song-a")
        val result = SearchVideoResult(video("video-a", "A"), relatedSongRef = songA)
        val relationRepository = RecordingRelationRepository {
            RemoteDataResult.Failure(RemoteDataError.Network)
        }
        val owner = owner(
            repository = RecordingRepository {
                RemoteDataResult.Success(SearchVideoResults(totalCount = 1, videos = listOf(result)))
            },
            relationRepository = relationRepository,
        )

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()

        val content = owner.state as SearchVideoRemoteState.Content
        assertEquals(result.video.id, content.results.videos.single().video.id)
        assertEquals(null, content.results.videos.single().relationArtworkUrl)
        assertEquals(1, relationRepository.requests.size)
    }

    @Test
    fun staleRelationGenerationCannotEnrichNewerAcceptedQuery() = runBlocking {
        val songA = song("song-a")
        val videoA = video("video-a", "A")
        val pendingA = CompletableDeferred<RemoteDataResult<VideoRelationBatch>>()
        val relationA = SongVideoRelation(songA, videoA.remoteRef)
        val relationRepository = RecordingRelationRepository { refs ->
            if (refs == listOf(songA)) pendingA.await() else RemoteDataResult.Success(emptyBatch())
        }
        val repository = RecordingRepository { query ->
            when (query) {
                "A" -> RemoteDataResult.Success(
                    SearchVideoResults(1, listOf(SearchVideoResult(videoA, relatedSongRef = songA))),
                )
                "B" -> RemoteDataResult.Success(
                    SearchVideoResults(1, listOf(SearchVideoResult(video("video-b", "B")))),
                )
                else -> error("unexpected query")
            }
        }
        val owner = owner(repository, relationRepository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        assertEquals("A", (owner.state as SearchVideoRemoteState.Content).query)

        owner.acceptSubmittedQuery("B")
        owner.ensureSubmittedQuery("B")
        yield()
        assertEquals("B", (owner.state as SearchVideoRemoteState.Content).query)

        pendingA.complete(
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(songA to listOf(relationA)),
                    renditionsByVideo = emptyMap(),
                    rawArtworkByRelation = mapOf(
                        relationA.identity to "https://imge.kugou.com/stdmusic/{size}/stale.jpg",
                    ),
                ),
            ),
        )
        yield()

        val finalState = owner.state as SearchVideoRemoteState.Content
        assertEquals("B", finalState.query)
        assertEquals("B", finalState.results.videos.single().video.title)
        assertEquals(null, finalState.results.videos.single().relationArtworkUrl)
    }

    @Test
    fun repeatedSameQueryWhileRelationIsPendingDoesNotDuplicateEnrichmentRequest() = runBlocking {
        val songA = song("song-a")
        val pending = CompletableDeferred<RemoteDataResult<VideoRelationBatch>>()
        val relationRepository = RecordingRelationRepository { pending.await() }
        val owner = owner(
            repository = RecordingRepository {
                RemoteDataResult.Success(
                    SearchVideoResults(1, listOf(SearchVideoResult(video("video-a", "A"), relatedSongRef = songA))),
                )
            },
            relationRepository = relationRepository,
        )

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()
        assertTrue(owner.state is SearchVideoRemoteState.Content)
        owner.ensureSubmittedQuery("Q")
        owner.ensureSubmittedQuery(" Q ")
        yield()

        assertEquals(listOf(listOf(songA)), relationRepository.requests)
        pending.complete(RemoteDataResult.Success(emptyBatch()))
        yield()
    }

    @Test
    fun routedLiteVideoNeverDispatchesStandardRelationEnrichment() = runBlocking {
        val songRef = song("song-a")
        val relationRepository = RecordingRelationRepository {
            RemoteDataResult.Success(emptyBatch())
        }
        val owner = owner(
            repository = RecordingRepository {
                RemoteDataResult.Success(
                    SearchVideoResults(
                        1,
                        listOf(
                            SearchVideoResult(
                                video = video("mv-a", "Lite MV"),
                                relatedSongRef = songRef,
                            ),
                        ),
                    ),
                )
            },
            relationRepository = relationRepository,
        )
        val operation = SearchSubmittedOperation("Q", KugouBackend.LITE, 7L)

        owner.ensureSubmittedOperation(operation)
        yield()

        val content = owner.state as SearchVideoRemoteState.Content
        assertEquals(KugouBackend.LITE, content.requestIdentity?.routeBinding?.actualBackend)
        assertTrue(relationRepository.requests.isEmpty())
        assertEquals(null, content.results.videos.single().relationArtworkUrl)
    }

    private fun CoroutineScope.owner(
        repository: SearchVideoRepository,
        relationRepository: VideoRelationRepository = RecordingRelationRepository {
            RemoteDataResult.Success(emptyBatch())
        },
    ) = SearchVideoStateOwner(
        repository = repository,
        videoRelationRepository = relationRepository,
        requestScope = this,
    )

    private class RecordingRepository(
        private val result: suspend RecordingRepository.(String) -> RemoteDataResult<SearchVideoResults>,
    ) : SearchVideoRepository {
        val queries = mutableListOf<String>()
        override suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults> {
            queries += query
            return result(query)
        }
    }

    private class RecordingRelationRepository(
        private val result: suspend (List<RemoteCatalogRef>) -> RemoteDataResult<VideoRelationBatch>,
    ) : VideoRelationRepository {
        val requests = mutableListOf<List<RemoteCatalogRef>>()

        override suspend fun loadRelations(songRefs: List<RemoteCatalogRef>): RemoteDataResult<VideoRelationBatch> {
            requests += songRefs
            return result(songRefs)
        }
    }

    private fun results(title: String) = SearchVideoResults(
        totalCount = 1,
        videos = listOf(
            SearchVideoResult(
                video = Video(
                    remoteRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, title),
                    title = title,
                    durationMs = 1_000L,
                ),
            ),
        ),
    )

    private fun song(nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)

    private fun video(nativeId: String, title: String) = Video(
        remoteRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, nativeId),
        title = title,
        durationMs = 1_000L,
    )

    private fun emptyBatch() = VideoRelationBatch(
        relationsBySong = emptyMap(),
        renditionsByVideo = emptyMap(),
    )
}
