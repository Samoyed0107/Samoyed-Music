package com.wenking.samoyedmusic.feature.video.download.platform

import android.content.Context
import com.wenking.samoyedmusic.feature.video.defaultVideoSourceRepository
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadCoordinator
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionController
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadLifecycleCoordinator
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationSnapshot
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStorageLayout
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadTransferEngine
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadPublisher

internal data class VideoDownloadProductionRuntime(
    val repository: VideoDownloadRepository,
    val lifecycleCoordinator: VideoDownloadLifecycleCoordinator,
    val executionAuthority: VideoDownloadExecutionAuthority,
    val executionHost: VideoDownloadExecutionHost,
    val scheduler: VideoDownloadPlatformScheduler,
    val cancellationHost: VideoDownloadCancellationHost,
    val notificationFactory: VideoDownloadNotificationFactory,
    val notificationIds: VideoDownloadNotificationIdRegistry,
) {
    fun presentationTitle(operationId: VideoDownloadOperationId): String? = when (
        val snapshot = repository.getOperationSnapshot(operationId)
    ) {
        is VideoDownloadOperationSnapshot.Active -> snapshot.attempt.presentation.title
        is VideoDownloadOperationSnapshot.Completed -> snapshot.completed.presentation.title
        VideoDownloadOperationSnapshot.Missing -> null
    }
}

/** Single default-process production graph shared by UIDT, WorkManager, and the future R3 owner. */
internal object ProductionVideoDownloadGraph {
    @Volatile
    private var runtime: VideoDownloadProductionRuntime? = null

    fun get(context: Context): VideoDownloadProductionRuntime = runtime ?: synchronized(this) {
        runtime ?: createRuntime(context).also { runtime = it }
    }

    internal fun createRuntime(context: Context): VideoDownloadProductionRuntime {
        val applicationContext = context.applicationContext
        val repository = AtomicFileVideoDownloadRepository(applicationContext)
        val storageLayout = VideoDownloadStorageLayout(applicationContext.noBackupFilesDir)
        val lifecycle = VideoDownloadLifecycleCoordinator(
            repository = repository,
            storageLayout = storageLayout,
            sourceRepository = defaultVideoSourceRepository(),
            transferEngine = VideoDownloadTransferEngine(),
        )
        val completion = VideoDownloadCoordinator(
            repository = repository,
            publisher = MediaStoreVideoDownloadPublisher(applicationContext),
        )
        val authority = R1VideoDownloadExecutionAuthority(
            VideoDownloadExecutionController(repository, lifecycle, completion),
        )
        val scheduler = AndroidVideoDownloadPlatformScheduler(applicationContext)
        return VideoDownloadProductionRuntime(
            repository = repository,
            lifecycleCoordinator = lifecycle,
            executionAuthority = authority,
            executionHost = VideoDownloadExecutionHost(authority),
            scheduler = scheduler,
            cancellationHost = VideoDownloadCancellationHost(authority, scheduler),
            notificationFactory = VideoDownloadNotificationFactory(applicationContext),
            notificationIds = VideoDownloadNotificationIdRegistry(),
        )
    }

    internal fun resetForTest() {
        synchronized(this) { runtime = null }
    }
}
