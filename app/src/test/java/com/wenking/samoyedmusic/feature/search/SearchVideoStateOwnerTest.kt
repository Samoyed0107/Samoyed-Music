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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideoStateOwnerTest {
    @Test
    fun nativeLitePicsSurviveAppendViewportReentryAndOperationReplacementWithoutPosterRequests() = runBlocking {
        val requests = mutableListOf<okhttp3.Request>()
        val repository = com.wenking.samoyedmusic.feature.search.remote.KugouLiteVideoSearchRemoteDataSource(
            requestFactory = com.wenking.samoyedmusic.data.remote.kugou.KugouLiteVideoSearchRequestFactory(),
            executeRequest = { request ->
                requests += request
                val page = request.url.queryParameter("page")!!.toInt()
                val rows = if (page == 1) """{"MvID":117613,"MvName":"晴天","Pic":"20200620174316264397.jpg"}"""
                    else """{"MvID":592096,"MvName":"青花瓷","Pic":"20231213174015731863.jpg"}"""
                RemoteDataResult.Success(com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse(200,
                    """{"status":1,"error_code":0,"data":{"page":$page,"pagesize":30,"from":${(page - 1) * 30},"size":30,"total":31,"lists":[$rows]}}"""))
            },
        )
        val owner = owner(repository)
        var posterRequests = 0
        owner.artworkRepository = com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository(execute = {
            posterRequests++
            RemoteDataResult.Failure(RemoteDataError.Network)
        })
        val operation = SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 7L)
        owner.ensureSubmittedOperation(operation)
        yield()
        owner.loadMoreSubmittedOperation(operation)
        yield()
        val content = owner.state as SearchVideoRemoteState.Content
        assertEquals(KugouBackend.LITE, content.requestIdentity?.routeBinding?.actualBackend)
        assertEquals(listOf("117613", "592096"), content.results.videos.map { it.video.providerVideoId })
        assertEquals(listOf(
            "https://imge.kugou.com/mvhdpic/480/20200620/20200620174316264397.jpg",
            "https://imge.kugou.com/mvhdpic/480/20231213/20231213174015731863.jpg",
        ), content.results.videos.map { it.relationArtworkUrl })
        owner.loadVisibleArtwork(content.results.videos.map { it.video.id })
        owner.setArtworkActive(false)
        owner.setArtworkActive(true)
        yield()
        assertEquals(content, owner.state)
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.url.queryParameter("appid") == "3116" && it.url.queryParameter("clientver") == "11440" })
        assertEquals(0, posterRequests)
        owner.acceptSubmittedOperation(SearchSubmittedOperation("new", KugouBackend.STANDARD, 8L))
        assertTrue(owner.state is SearchVideoRemoteState.Idle)
        owner.loadVisibleArtwork(content.results.videos.map { it.video.id })
        yield()
        assertTrue(owner.state is SearchVideoRemoteState.Idle)
        assertEquals(0, posterRequests)
    }

    @Test
    fun visibleEarlierRowsRecoverWithoutBackfillingOtherPages() = runBlocking {
        val owner = owner(object : SearchVideoRepository {
            override suspend fun searchVideos(query: String) = searchVideos(query, 1)
            override suspend fun searchVideos(query: String, page: Int) = RemoteDataResult.Success(
                SearchVideoResults(90, ((page - 1) * 30 + 1..page * 30).map {
                    SearchVideoResult(video(it.toString(), "MV $it"))
                }),
            )
        })
        owner.setArtworkActive(false)
        owner.artworkRepository = com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository(execute = { request ->
            val buffer = okio.Buffer()
            request.body!!.writeTo(buffer)
            val ids = com.google.gson.JsonParser.parseString(buffer.readUtf8()).asJsonObject["data"].asJsonArray
                .map { it.asJsonObject["video_id"].asString }
            RemoteDataResult.Success(com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse(200,
                """{"status":1,"error_code":0,"data":[${ids.joinToString(",") { """{"video_id":"$it","cover":"https://img.example/$it.jpg"}""" }}]}"""))
        })
        val operation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 0L)
        owner.ensureSubmittedOperation(operation)
        yield()
        repeat(2) { owner.loadMoreSubmittedOperation(operation); yield() }
        owner.setArtworkActive(true)
        yield()
        val before = owner.state as SearchVideoRemoteState.Content
        val visible = before.results.videos.drop(30).take(2).map { it.video.id }
        owner.loadVisibleArtwork(visible + "unrequested-video")
        yield()
        val after = owner.state as SearchVideoRemoteState.Content
        assertEquals(listOf("https://img.example/31.jpg", "https://img.example/32.jpg"),
            after.results.videos.drop(30).take(2).map { it.relationArtworkUrl })
        assertTrue(after.results.videos.drop(32).all { it.relationArtworkUrl == null })
        assertEquals(before.pagination, after.pagination)
        assertEquals(before.requestIdentity, after.requestIdentity)
        owner.setArtworkActive(false)
        owner.loadVisibleArtwork(after.results.videos.drop(60).map { it.video.id })
        yield()
        assertEquals(after, owner.state)
        owner.setArtworkActive(true)
        yield()
        assertTrue((owner.state as SearchVideoRemoteState.Content).results.videos.drop(60)
            .all { it.relationArtworkUrl != null })
    }

    @Test
    fun reentryRecoversFirstPagePostersAfterMultiPageCancellation() = runBlocking {
        val owner = owner(object : SearchVideoRepository {
            override suspend fun searchVideos(query: String) = searchVideos(query, 1)
            override suspend fun searchVideos(query: String, page: Int) = RemoteDataResult.Success(
                SearchVideoResults(90, ((page - 1) * 30 + 1..page * 30).map {
                    SearchVideoResult(video(it.toString(), "MV $it"))
                }),
            )
        })
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var suspended = true
        owner.artworkRepository = com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository(execute = { request ->
            if (suspended) {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
            val buffer = okio.Buffer()
            request.body!!.writeTo(buffer)
            val ids = com.google.gson.JsonParser.parseString(buffer.readUtf8()).asJsonObject["data"].asJsonArray
                .map { it.asJsonObject["video_id"].asString }
            RemoteDataResult.Success(com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse(200,
                """{"status":1,"error_code":0,"data":[${ids.joinToString(",") { """{"video_id":"$it","cover":"https://img.example/$it.jpg"}""" }}]}"""))
        })
        val operation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 0L)
        owner.ensureSubmittedOperation(operation)
        withTimeout(5000) { started.await() }
        owner.loadMoreSubmittedOperation(operation)
        yield()
        val before = owner.state as SearchVideoRemoteState.Content
        assertEquals(60, before.results.videos.size)
        owner.setArtworkActive(false)
        withTimeout(5000) { cancelled.await() }
        suspended = false
        owner.setArtworkActive(true)
        yield()
        val after = owner.state as SearchVideoRemoteState.Content
        assertEquals("https://img.example/1.jpg", after.results.videos.first().relationArtworkUrl)
        assertEquals(before.pagination, after.pagination)
        assertEquals(before.requestIdentity, after.requestIdentity)
        assertEquals(before.results.videos.map { it.video }, after.results.videos.map { it.video })
    }

    @Test
    fun appendUsesCurrentRowsWhenEarlierPosterCompletesDuringPageRequest() = runBlocking {
        val secondPage = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val posterReady = CompletableDeferred<Unit>()
        val posterStarted = CompletableDeferred<Unit>()
        val owner = owner(object : SearchVideoRepository {
            override suspend fun searchVideos(query: String) = searchVideos(query, 1)
            override suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> =
                if (page == 1) RemoteDataResult.Success(SearchVideoResults(2, listOf(SearchVideoResult(video("1", "First")))))
                else secondPage.await()
        })
        owner.artworkRepository = com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository(execute = { request ->
            val buffer = okio.Buffer()
            request.body!!.writeTo(buffer)
            val id = com.google.gson.JsonParser.parseString(buffer.readUtf8()).asJsonObject["data"].asJsonArray.single().asJsonObject["video_id"].asString
            if (id == "1") { posterStarted.complete(Unit); posterReady.await() }
            RemoteDataResult.Success(com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse(200,
                """{"status":1,"error_code":0,"data":[{"video_id":"$id","cover":"https://img.example/$id.jpg"}]}"""))
        })
        val operation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 0L)
        owner.ensureSubmittedOperation(operation)
        withTimeout(5000) { posterStarted.await() }
        owner.loadMoreSubmittedOperation(operation)
        yield()
        assertTrue((owner.state as SearchVideoRemoteState.Content).pagination.loadingMore)
        posterReady.complete(Unit)
        yield()
        assertEquals("https://img.example/1.jpg", (owner.state as SearchVideoRemoteState.Content).results.videos.first().relationArtworkUrl)
        secondPage.complete(RemoteDataResult.Success(SearchVideoResults(2, listOf(SearchVideoResult(video("2", "Second"))))))
        yield()
        yield()
        val after = owner.state as SearchVideoRemoteState.Content
        assertEquals(listOf("https://img.example/1.jpg", "https://img.example/2.jpg"), after.results.videos.map { it.relationArtworkUrl })
        assertEquals(2, after.pagination.loadedCount)
        assertEquals(3, after.pagination.nextPage)
        assertTrue(!after.pagination.loadingMore && !after.pagination.hasMore && after.pagination.appendError == null)
    }

    @Test
    fun optionalPosterRequestCancelsWhenCategoryLeavesAndWhenOperationChanges() = runBlocking {
        val starts = Channel<Unit>(Channel.UNLIMITED)
        val cancels = Channel<Unit>(Channel.UNLIMITED)
        val owner = owner(RecordingRepository {
            RemoteDataResult.Success(SearchVideoResults(1, listOf(SearchVideoResult(video("101", "MV")))))
        })
        owner.artworkRepository = com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository(execute = {
            starts.send(Unit)
            try { awaitCancellation() } finally { cancels.trySend(Unit) }
        })
        val first = SearchSubmittedOperation("A", KugouBackend.STANDARD, 0L)
        owner.ensureSubmittedOperation(first)
        withTimeout(5000) { starts.receive() }
        assertTrue(owner.state is SearchVideoRemoteState.Content)
        owner.setArtworkActive(false)
        withTimeout(5000) { cancels.receive() }
        assertTrue(owner.state is SearchVideoRemoteState.Content)
        owner.setArtworkActive(true)
        withTimeout(5000) { starts.receive() }
        owner.acceptSubmittedOperation(SearchSubmittedOperation("B", KugouBackend.LITE, 1L))
        withTimeout(5000) { cancels.receive() }
        assertTrue(owner.state is SearchVideoRemoteState.Idle)
    }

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
