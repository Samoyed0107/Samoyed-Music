package com.wenking.samoyedmusic.feature.video.download.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPersistentState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadProductionRuntime
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal fun interface VideoDownloadLibraryRuntime {
    fun loadState(): VideoDownloadPersistentState
    fun retireMissingCompleted(expected: CompletedVideoDownload): Boolean = false
}

internal class RepositoryVideoDownloadLibraryRuntime(
    private val repository: VideoDownloadRepository,
) : VideoDownloadLibraryRuntime {
    override fun loadState(): VideoDownloadPersistentState = repository.loadState()

    override fun retireMissingCompleted(expected: CompletedVideoDownload): Boolean =
        repository.removeCompletedIfCurrent(expected)
}

internal interface VideoDownloadLibraryCommands {
    fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult
    fun cancelScheduledExecution(operationId: VideoDownloadOperationId)
    fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult
    fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult
}

internal class ProductionVideoDownloadLibraryCommands(
    private val graph: VideoDownloadProductionRuntime,
) : VideoDownloadLibraryCommands {
    override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) =
        graph.executionAuthority.pause(operationId, nowEpochMillis)

    override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) =
        graph.scheduler.cancelScheduledExecution(operationId)

    override fun scheduleResume(operationId: VideoDownloadOperationId) =
        graph.scheduleUserResume(operationId)

    override fun cancel(operationId: VideoDownloadOperationId) = graph.cancellationHost.cancel(operationId)
}

/**
 * One manager owner reads R1 durable state and holds only screen-local refresh and command feedback.
 */
class VideoDownloadLibraryOwner internal constructor(
    private val runtime: VideoDownloadLibraryRuntime,
    private val projector: VideoDownloadLibraryProjector,
    private val commands: VideoDownloadLibraryCommands? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val refreshIntervalMillis: Long = 1_500L,
) {
    private val refreshMutex = Mutex()
    private val commandNotices = mutableMapOf<VideoDownloadOperationId, Pair<VideoDownloadAttemptPhase, String>>()
    private var visibleScope: CoroutineScope? = null
    private var pollingJob: Job? = null

    var state by mutableStateOf<VideoDownloadLibraryState>(VideoDownloadLibraryState.Loading)
        private set

    /** Starts a single conservative read loop only while this manager is visible with active O1s. */
    fun startVisibleRefresh(scope: CoroutineScope) {
        visibleScope = scope
        updatePolling()
    }

    fun stopVisibleRefresh() {
        visibleScope = null
        pollingJob?.cancel()
        pollingJob = null
    }

    suspend fun pause(operationId: VideoDownloadOperationId) {
        val authority = commands ?: return
        val before = activeRow(operationId) ?: return
        if (before.phase !in setOf(
                VideoDownloadAttemptPhase.Ready,
                VideoDownloadAttemptPhase.Resolving,
                VideoDownloadAttemptPhase.TransferInProgress,
            )) return
        try {
            withContext(ioDispatcher) { authority.pause(operationId, nowEpochMillis()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            commandNotices[operationId] = before.phase to "暂停失败"
            refresh()
            return
        }
        refresh()
        if (activeRow(operationId)?.phase == VideoDownloadAttemptPhase.Paused) {
            try {
                withContext(ioDispatcher) { authority.cancelScheduledExecution(operationId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                commandNotices[operationId] = VideoDownloadAttemptPhase.Paused to "暂停调度清理失败"
            }
            refresh()
        } else {
            activeRow(operationId)?.let { commandNotices[operationId] = it.phase to "暂停失败" }
            refresh()
        }
    }

    suspend fun resume(operationId: VideoDownloadOperationId) {
        val authority = commands ?: return
        val before = activeRow(operationId) ?: return
        val retryableLite = before.rendition.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE &&
            before.phase in setOf(VideoDownloadAttemptPhase.FailedSource, VideoDownloadAttemptPhase.FailedTransfer)
        if (before.phase != VideoDownloadAttemptPhase.Paused && !retryableLite) return
        val result = try {
            withContext(ioDispatcher) { authority.scheduleResume(operationId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            commandNotices[operationId] = before.phase to "恢复调度失败"
            refresh()
            return
        }
        val notice = when (result) {
            is VideoDownloadScheduleResult.Scheduled,
            is VideoDownloadScheduleResult.AlreadyScheduled -> "已安排恢复"
            is VideoDownloadScheduleResult.Rejected -> "恢复调度失败"
        }
        // A terminal retry can fail back into the same phase before the next refresh. Never
        // attach a disabling pending-Resume notice to that failed phase; the scheduler dedupes
        // repeat clicks while the durable user authorization transitions through Paused.
        if (retryableLite && result !is VideoDownloadScheduleResult.Rejected) {
            commandNotices.remove(operationId)
        } else {
            commandNotices[operationId] = before.phase to notice
        }
        refresh()
    }

    suspend fun cancel(operationId: VideoDownloadOperationId) {
        val authority = commands ?: return
        val before = activeRow(operationId) ?: return
        val result = try {
            withContext(ioDispatcher) { authority.cancel(operationId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            commandNotices[operationId] = before.phase to "取消失败"
            refresh()
            return
        }
        commandNotices.remove(operationId)
        refresh()
        if (result is VideoDownloadExecutionResult.TerminalFailure) {
            activeRow(operationId)?.let { commandNotices[operationId] = it.phase to "取消失败" }
            refresh()
        }
    }

    private fun activeRow(operationId: VideoDownloadOperationId): VideoDownloadActiveItem? =
        (state as? VideoDownloadLibraryState.Content)?.activeRows?.firstOrNull { it.operationId == operationId }

    suspend fun refresh() {
        refreshMutex.lock()
        try {
            val durable = try {
                withContext(ioDispatcher) { runtime.loadState() }
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                if (failure is Error) throw failure
                state = VideoDownloadLibraryState.RepositoryError(failure.toString())
                updatePolling()
                return
            }
            var projected = withContext(ioDispatcher) { projector.project(durable) }
            if (projected is VideoDownloadLibraryState.Content) {
                val missingOperationIds = projected.rows
                    .filter { it.assetAvailability is VideoDownloadAssetAvailability.Missing }
                    .map { it.operationId }
                    .toSet()
                if (missingOperationIds.isNotEmpty()) {
                    val retiredOperationIds = try {
                        withContext(ioDispatcher) {
                            durable.completedById.values
                                .filter { it.operationId in missingOperationIds }
                                .filter { runtime.retireMissingCompleted(it) }
                                .map { it.operationId }
                                .toSet()
                        }
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        if (failure is Error) throw failure
                        state = VideoDownloadLibraryState.RepositoryError(failure.toString())
                        updatePolling()
                        return
                    }
                    if (retiredOperationIds.isNotEmpty()) {
                        val reconciledDurable = durable.copy(
                            completedById = durable.completedById.filterValues {
                                it.operationId !in retiredOperationIds
                            },
                        )
                        projected = withContext(ioDispatcher) { projector.project(reconciledDurable) }
                    }
                }
            }
            state = if (projected is VideoDownloadLibraryState.Content) {
                val activeIds = projected.activeRows.map { it.operationId }.toSet()
                commandNotices.keys.retainAll(activeIds)
                projected.copy(activeRows = projected.activeRows.map { row ->
                    val notice = commandNotices[row.operationId]
                    if (notice?.first == row.phase) {
                        row.copy(commandNotice = notice.second)
                    } else {
                        commandNotices.remove(row.operationId)
                        row
                    }
                })
            } else {
                commandNotices.clear()
                projected
            }
            updatePolling()
        } finally {
            refreshMutex.unlock()
        }
    }

    private fun updatePolling() {
        val scope = visibleScope
        val active = (state as? VideoDownloadLibraryState.Content)?.activeRows?.isNotEmpty() == true
        if (scope == null || !active) {
            pollingJob?.cancel()
            pollingJob = null
        } else if (pollingJob?.isActive != true) {
            pollingJob = scope.launch {
                while (isActive) {
                    delay(refreshIntervalMillis)
                    refresh()
                }
            }
        }
    }
}
