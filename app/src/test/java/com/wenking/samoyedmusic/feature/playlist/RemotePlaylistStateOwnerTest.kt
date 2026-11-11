package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePlaylistStateOwnerTest {
    @Test
    fun idleLoadContentAndSameIdIdempotence() = runBlocking {
        val repository = CountingRepository { RemoteDataResult.Success(detail(it, sourceCount = 1)) }
        val owner = owner(repository)
        assertEquals(RemotePlaylistState.Idle, owner.state)

        owner.ensurePlaylist("A")
        yield()
        owner.ensurePlaylist("A")
        yield()

        assertEquals(1, repository.ids.size)
        assertTrue(owner.state is RemotePlaylistState.Content)
        assertEquals("A", owner.state.canonicalPlaylistId)
    }

    @Test
    fun successfulZeroProviderMembershipBecomesEmpty() = runBlocking {
        val owner = owner(CountingRepository { RemoteDataResult.Success(detail(it, sourceCount = 0)) })

        owner.ensurePlaylist("A")
        yield()

        assertEquals(RemotePlaylistState.Empty("A"), owner.state)
    }

    @Test
    fun identitylessOnlyMembershipRemainsContent() = runBlocking {
        val identityless = detail("A", sourceCount = 0).copy(
            providerReportedSongCount = 1,
            providerRawRowsLoaded = 1,
            providerPagesComplete = true,
            tracksComplete = false,
        )
        val owner = owner(CountingRepository { RemoteDataResult.Success(identityless) })

        owner.ensurePlaylist("A")
        yield()

        assertTrue(owner.state is RemotePlaylistState.Content)
        val content = owner.state as RemotePlaylistState.Content
        assertEquals(1, content.detail.providerRawRowsLoaded)
        assertTrue(content.detail.songCountLabel.contains("暂无可验证播放身份"))
    }

    @Test
    fun repeatedRetryWhileSameResumeIntentIsInFlightCoalescesToOneRequest() = runBlocking {
        val partial = detail("A", 30).copy(
            tracksComplete = false,
            providerReportedSongCount = 60,
            providerRawRowsLoaded = 30,
            providerPagesComplete = false,
            providerResumeCursor = 30,
        )
        val release = CompletableDeferred<RemoteDataResult<PlaylistDetail>>()
        var resumes = 0
        val repository = object : RemotePlaylistRepository {
            override suspend fun loadPlaylist(canonicalPlaylistId: String) =
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

            override suspend fun loadPlaylistIncrementally(
                canonicalPlaylistId: String,
                onPartial: (PlaylistDetail) -> Unit,
            ): RemoteDataResult<PlaylistDetail> {
                onPartial(partial)
                return RemoteDataResult.Failure(RemoteDataError.Network)
            }

            override suspend fun resumePlaylistIncrementally(
                canonicalPlaylistId: String,
                partial: PlaylistDetail,
                snapshot: LitePlaylistSearchSnapshot?,
                onPartial: (PlaylistDetail) -> Unit,
            ): RemoteDataResult<PlaylistDetail> {
                resumes++
                return release.await()
            }
        }
        val owner = owner(repository)
        owner.ensurePlaylist("A")
        yield()
        owner.retry("A")
        yield()
        owner.retry("A")
        owner.retry("A")
        yield()
        assertEquals(1, resumes)
        release.complete(RemoteDataResult.Failure(RemoteDataError.Timeout))
        yield()
    }

    @Test
    fun errorDoesNotRetryImplicitlyAndExplicitRetryStartsOneAttempt() = runBlocking {
        val repository = CountingRepository { id ->
            if (ids.size == 1) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(detail(id, 1))
        }
        val owner = owner(repository)

        owner.ensurePlaylist("A")
        yield()
        owner.ensurePlaylist("A")
        yield()
        assertEquals(RemotePlaylistState.Error("A", RemoteDataError.Network), owner.state)
        assertEquals(1, repository.ids.size)

        owner.retry("A")
        yield()
        assertEquals(2, repository.ids.size)
        assertTrue(owner.state is RemotePlaylistState.Content)
    }

    @Test
    fun lateOlderResultCannotOverwriteNewerPlaylist() = runBlocking {
        val a = CompletableDeferred<RemoteDataResult<PlaylistDetail>>()
        val b = CompletableDeferred<RemoteDataResult<PlaylistDetail>>()
        val repository = CountingRepository { id -> if (id == "A") a.await() else b.await() }
        val owner = owner(repository)

        owner.ensurePlaylist("A")
        yield()
        owner.ensurePlaylist("B")
        yield()
        b.complete(RemoteDataResult.Success(detail("B", 1)))
        yield()
        a.complete(RemoteDataResult.Success(detail("A", 1)))
        yield()

        val state = owner.state as RemotePlaylistState.Content
        assertEquals("B", state.canonicalPlaylistId)
        assertEquals("B", state.detail.id)
    }

    @Test
    fun providerFailureHasNoFakeFallback() = runBlocking {
        val owner = owner(
            CountingRepository {
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(123, "provider"))
            },
        )

        owner.ensurePlaylist("A")
        yield()

        assertEquals(
            RemotePlaylistState.Error("A", RemoteDataError.ProviderFailure(123, "provider")),
            owner.state,
        )
    }

    @Test
    fun laterPageFailureKeepsPartialContentAndRetryResumesInsteadOfReloadingFirstPage() = runBlocking {
        val partial = detail("A", 30).copy(
            tracksComplete = false,
            providerReportedSongCount = 60,
            providerRawRowsLoaded = 30,
            providerPagesComplete = false,
        )
        val complete = partial.copy(
            tracksComplete = true,
            providerRawRowsLoaded = 60,
            providerPagesComplete = true,
        )
        var initialLoads = 0
        var resumes = 0
        val repository = object : RemotePlaylistRepository {
            override suspend fun loadPlaylist(canonicalPlaylistId: String) =
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

            override suspend fun loadPlaylistIncrementally(
                canonicalPlaylistId: String,
                onPartial: (PlaylistDetail) -> Unit,
            ): RemoteDataResult<PlaylistDetail> {
                initialLoads++
                onPartial(partial)
                return RemoteDataResult.Failure(RemoteDataError.Network)
            }

            override suspend fun resumePlaylistIncrementally(
                canonicalPlaylistId: String,
                partial: PlaylistDetail,
                snapshot: LitePlaylistSearchSnapshot?,
                onPartial: (PlaylistDetail) -> Unit,
            ): RemoteDataResult<PlaylistDetail> {
                resumes++
                assertEquals(30, partial.providerRawRowsLoaded)
                onPartial(complete)
                return RemoteDataResult.Success(complete)
            }
        }
        val owner = owner(repository)

        owner.ensurePlaylist("A")
        yield()
        val failedPartial = owner.state as RemotePlaylistState.Content
        assertEquals(RemoteDataError.Network, failedPartial.appendError)
        assertEquals(30, failedPartial.detail.providerRawRowsLoaded)

        owner.retry("A")
        yield()
        val final = owner.state as RemotePlaylistState.Content
        assertEquals(null, final.appendError)
        assertTrue(final.detail.providerPagesComplete)
        assertEquals(1, initialLoads)
        assertEquals(1, resumes)
    }

    private fun CoroutineScope.owner(repository: RemotePlaylistRepository) =
        RemotePlaylistStateOwner(repository = repository, requestScope = this)

    private class CountingRepository(
        private val result: suspend CountingRepository.(String) -> RemoteDataResult<PlaylistDetail>,
    ) : RemotePlaylistRepository {
        val ids = mutableListOf<String>()

        override suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> {
            ids += canonicalPlaylistId
            return result(canonicalPlaylistId)
        }
    }

    private fun detail(id: String, sourceCount: Int) = PlaylistDetail(
        playlist = PlaylistSummary(
            id = id,
            title = id,
            songCount = sourceCount,
            description = null,
            origin = PlaylistOrigin.RemoteCatalog,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        creator = null,
        description = null,
        tags = emptyList(),
        tracks = emptyList(),
        downloadCapabilities = emptyList(),
        sourceTrackCount = sourceCount,
        creatorVerified = false,
    )
}
