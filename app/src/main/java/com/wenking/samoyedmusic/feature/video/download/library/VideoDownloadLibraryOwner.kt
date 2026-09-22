package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPersistentState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal fun interface VideoDownloadLibraryRuntime {
    fun loadState(): VideoDownloadPersistentState
}

internal class RepositoryVideoDownloadLibraryRuntime(
    private val repository: VideoDownloadRepository,
) : VideoDownloadLibraryRuntime {
    override fun loadState(): VideoDownloadPersistentState = repository.loadState()
}

/**
 * Owns only transient library projection state. R4-3 is responsible for invoking refresh on entry/lifecycle events.
 * No polling is started here because truthful product visibility does not exist in R4-1.
 */
class VideoDownloadLibraryOwner internal constructor(
    private val runtime: VideoDownloadLibraryRuntime,
    private val projector: VideoDownloadLibraryProjector,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val refreshMutex = Mutex()

    @Volatile
    var state: VideoDownloadLibraryState = VideoDownloadLibraryState.Loading
        private set

    suspend fun refresh() {
        refreshMutex.lock()
        try {
            val durable = try {
                withContext(ioDispatcher) { runtime.loadState() }
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                if (failure is Error) throw failure
                state = VideoDownloadLibraryState.RepositoryError(failure.toString())
                return
            }
            state = withContext(ioDispatcher) { projector.project(durable) }
        } finally {
            refreshMutex.unlock()
        }
    }
}
