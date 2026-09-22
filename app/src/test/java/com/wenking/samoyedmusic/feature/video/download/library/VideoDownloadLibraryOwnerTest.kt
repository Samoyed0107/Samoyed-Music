package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.MemoryVideoDownloadStateFile
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPersistentState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStorageException
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadLibraryOwnerTest {
    @Test
    fun initialStateIsLoadingAndExplicitRefreshProjectsEmptyWithoutBackgroundPolling() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState())
        val owner = owner(runtime)

        assertEquals(VideoDownloadLibraryState.Loading, owner.state)
        assertEquals(0, runtime.loadCount)

        owner.refresh()

        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
        assertEquals(1, runtime.loadCount)
    }

    @Test
    fun laterDurableCompletionAppearsOnlyAfterExplicitRefresh() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState())
        val owner = owner(runtime)
        owner.refresh()
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)

        val completed = completed("vdo_library_owner_refresh_0001")
        runtime.persistentState = stateOf(completed)
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)

        owner.refresh()

        val content = owner.state as VideoDownloadLibraryState.Content
        assertEquals(listOf(completed.operationId), content.rows.map { it.operationId })
        assertEquals(2, runtime.loadCount)
    }

    @Test
    fun repositoryLoadFailureProjectsRepositoryErrorTruthfully() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState()).apply {
            failure = VideoDownloadStorageException("synthetic durable read failure")
        }
        val owner = owner(runtime)

        owner.refresh()

        val error = owner.state as VideoDownloadLibraryState.RepositoryError
        assertTrue(error.diagnostic.contains("synthetic durable read failure"))
    }

    @Test
    fun repositoryCancellationPropagatesWithoutFabricatingRepositoryError() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState()).apply {
            failure = CancellationException("surface left")
        }
        val owner = owner(runtime)
        var cancelled = false

        try {
            owner.refresh()
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(VideoDownloadLibraryState.Loading, owner.state)
    }

    @Test
    fun freshOwnerReconstructsSameRowsOrderingAndReinspectsAssetsFromSameDurableState() = runBlocking {
        val older = completed("vdo_library_owner_rebuild_0002", completedAt = 2L)
        val newer = completed("vdo_library_owner_rebuild_0001", completedAt = 3L)
        val stateFile = MemoryVideoDownloadStateFile()
        val initialRepository = AtomicFileVideoDownloadRepository(stateFile)
        commit(initialRepository, older)
        commit(initialRepository, newer)
        val inspector = CountingInspector()

        val first = owner(RepositoryVideoDownloadLibraryRuntime(initialRepository), inspector)
        first.refresh()
        val firstState = first.state

        val reopenedRepository = AtomicFileVideoDownloadRepository(stateFile)
        val reconstructed = owner(RepositoryVideoDownloadLibraryRuntime(reopenedRepository), inspector)
        reconstructed.refresh()

        assertEquals(firstState, reconstructed.state)
        val content = reconstructed.state as VideoDownloadLibraryState.Content
        assertEquals(listOf(newer.operationId, older.operationId), content.rows.map { it.operationId })
        assertEquals(4, inspector.inspections)
        assertEquals(setOf(newer.operationId, older.operationId), reopenedRepository.loadState().completedById.values.map { it.operationId }.toSet())
    }

    private fun owner(
        runtime: VideoDownloadLibraryRuntime,
        inspector: VideoDownloadAssetInspector = CountingInspector(),
    ) = VideoDownloadLibraryOwner(
        runtime = runtime,
        projector = VideoDownloadLibraryProjector(inspector),
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun commit(
        repository: AtomicFileVideoDownloadRepository,
        completed: CompletedVideoDownload,
    ) {
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/${completed.managedVideoDownloadId}.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = 1L,
        )
        repository.putAttempt(attempt)
        repository.commitCompleted(attempt.managedVideoDownloadId, completed)
    }

    private class FakeLibraryRuntime(
        var persistentState: VideoDownloadPersistentState,
    ) : VideoDownloadLibraryRuntime {
        var loadCount = 0
        var failure: Throwable? = null

        override fun loadState(): VideoDownloadPersistentState {
            loadCount += 1
            failure?.let { throw it }
            return persistentState
        }
    }

    private class CountingInspector : VideoDownloadAssetInspector {
        var inspections = 0

        override fun inspect(completed: CompletedVideoDownload): VideoDownloadAssetAvailability {
            inspections += 1
            return VideoDownloadAssetAvailability.Available(
                VideoDownloadCurrentAssetMetadata(
                    mediaStoreId = completed.asset.mediaStoreId,
                    byteSize = completed.asset.byteSize,
                    mimeType = "video/mp4",
                    displayName = "asset.mp4",
                ),
            )
        }
    }

    private fun stateOf(vararg completed: CompletedVideoDownload) = VideoDownloadPersistentState(
        completedById = completed.associateBy(CompletedVideoDownload::managedVideoDownloadId),
    )

    private fun completed(operation: String, completedAt: Long = 10L): CompletedVideoDownload {
        val operationId = VideoDownloadOperationId(operation)
        val rendition = VideoRendition(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "owner-video-$operation"),
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1280,
            height = 720,
            bitrate = 1_000_000L,
            filesize = 8L,
            providerHash = "owner-hash-$operation",
            containerFamily = "mp4",
        )
        val identity = VideoDownloadIdentity.from(rendition, 8L)
        val mediaId = operation.hashCode().toLong().let { if (it < 0L) -it else it } + 1L
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Owner Video", 90_000L),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = mediaId,
                contentUri = "content://media/external_primary/video/media/$mediaId",
                byteSize = 8L,
            ),
            completedAtEpochMillis = completedAt,
        )
    }
}
