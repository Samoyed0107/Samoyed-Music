package com.wenking.samoyedmusic.feature.video.download

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadAssetInspector
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.platform.ProductionVideoDownloadGraph
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface VideoDownloadProductRuntime {
    fun loadState(): VideoDownloadPersistentState
    fun snapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot
    fun invalidateIfAssetMissing(completed: CompletedVideoDownload): Boolean = false
    fun admit(
        rendition: VideoRendition,
        presentation: VideoDownloadPresentation,
        nowEpochMillis: Long,
    ): VideoDownloadAttempt
    fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult
    fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult
    fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult
    fun cancelScheduledExecution(operationId: VideoDownloadOperationId)
    fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult
}

private class ProductionVideoDownloadProductRuntime(context: Context) : VideoDownloadProductRuntime {
    private val runtime = ProductionVideoDownloadGraph.get(context.applicationContext)
    private val assetInspector = MediaStoreVideoDownloadAssetInspector(context.applicationContext)
    private val scheduler get() = runtime.scheduler
    private val cancellationHost get() = runtime.cancellationHost

    override fun loadState(): VideoDownloadPersistentState = runtime.repository.loadState()

    override fun snapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot =
        runtime.repository.getOperationSnapshot(operationId)

    override fun invalidateIfAssetMissing(completed: CompletedVideoDownload): Boolean {
        val availability = try {
            assetInspector.inspect(completed)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return false
        }
        if (availability !is VideoDownloadAssetAvailability.Missing) return false
        return runtime.repository.removeCompletedIfCurrent(completed)
    }

    override fun admit(
        rendition: VideoRendition,
        presentation: VideoDownloadPresentation,
        nowEpochMillis: Long,
    ): VideoDownloadAttempt = runtime.lifecycleCoordinator.admit(rendition, presentation, nowEpochMillis)

    override fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult =
        scheduler.schedule(operationId)

    override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult =
        scheduler.scheduleResume(operationId)

    override fun pause(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult = runtime.executionAuthority.pause(operationId, nowEpochMillis)

    override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
        scheduler.cancelScheduledExecution(operationId)
    }

    override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
        cancellationHost.cancel(operationId)
}

class VideoDownloadProductOwner internal constructor(
    private val relationRepository: VideoRelationRepository,
    private val runtime: VideoDownloadProductRuntime,
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val requestScope: CoroutineScope? = null,
    private val pollingIntervalMillis: Long? = DEFAULT_POLLING_INTERVAL_MILLIS,
    private val backend: KugouBackend = KugouBackend.STANDARD,
    private val liteDownloads: LiteVideoDownloadRepository? = null,
    private val liteSearchMvHash: String? = null,
) : ViewModel() {
    private val commandMutex = Mutex()
    private val scope: CoroutineScope get() = requestScope ?: viewModelScope
    private var currentVideo: Video? = null
    private var currentRelationSongRef: RemoteCatalogRef? = null
    private var trackedOperationId: VideoDownloadOperationId? = null
    private var optionsLoaded = false
    private var startRejection: VideoDownloadScheduleResult.Rejected? = null
    private var resumeRejection: VideoDownloadScheduleResult.Rejected? = null
    private var resumeScheduled = false
    private var pollingJob: Job? = null

    var state by mutableStateOf(VideoDownloadProductState())
        private set

    val canRetryOptions: Boolean
        get() = backend == KugouBackend.LITE && state.phase == VideoDownloadProductPhase.Error &&
            state.operationId == null

    fun open(video: Video, relationSongRef: RemoteCatalogRef?): Job = scope.launch {
        commandMutex.withLock {
            if (currentVideo?.remoteRef != video.remoteRef) {
                trackedOperationId = null
                optionsLoaded = false
                startRejection = null
                resumeRejection = null
                resumeScheduled = false
                state = VideoDownloadProductState(videoRef = video.remoteRef)
            }
            currentVideo = video
            currentRelationSongRef = relationSongRef
            refreshInternal(loadOptionsWhenIdle = true)
        }
    }

    fun refresh(): Job = scope.launch {
        commandMutex.withLock { refreshInternal(loadOptionsWhenIdle = true) }
    }

    fun download(onInitialScheduleAccepted: () -> Unit = {}): Job = scope.launch {
        commandMutex.withLock {
            val video = currentVideo ?: return@withLock
            if (trackedOperationId != null || state.phase == VideoDownloadProductPhase.Ambiguous) return@withLock
            when (state.options.size) {
                0 -> state = state.copy(phase = VideoDownloadProductPhase.Unavailable)
                1 -> if (state.options.single().enabled) {
                    admitAndSchedule(video, state.options.single(), onInitialScheduleAccepted)
                } else {
                    state = state.copy(phase = VideoDownloadProductPhase.ChoosingRendition)
                }
                else -> state = state.copy(phase = VideoDownloadProductPhase.ChoosingRendition, detail = null)
            }
        }
    }

    fun selectRendition(
        option: ExactRenditionOption,
        onInitialScheduleAccepted: () -> Unit = {},
    ): Job = scope.launch {
        commandMutex.withLock {
            val video = currentVideo ?: return@withLock
            if (trackedOperationId != null || state.phase != VideoDownloadProductPhase.ChoosingRendition) return@withLock
            val exact = state.options.firstOrNull { it == option } ?: return@withLock
            if (!exact.enabled) return@withLock
            admitAndSchedule(video, exact, onInitialScheduleAccepted)
        }
    }

    fun dismissRenditionChooser() {
        if (state.phase == VideoDownloadProductPhase.ChoosingRendition) {
            state = state.copy(phase = idlePhaseForOptions(state.options), detail = null)
        }
    }

    fun retryStart(onInitialScheduleAccepted: () -> Unit = {}): Job = scope.launch {
        commandMutex.withLock {
            val operationId = trackedOperationId ?: return@withLock
            if (state.phase != VideoDownloadProductPhase.StartRejected) return@withLock
            try {
                applyInitialSchedule(operationId, runtime.schedule(operationId), onInitialScheduleAccepted)
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    detail = "无法重新启动视频下载。",
                    schedulingRejection = null,
                    diagnostic = error.toString(),
                )
            }
        }
    }

    fun pause(): Job = scope.launch {
        commandMutex.withLock {
            val operationId = trackedOperationId ?: return@withLock
            try {
                val pauseResult = runtime.pause(operationId, nowEpochMillis())
                val durablyPaused = when (val snapshot = runtime.snapshot(operationId)) {
                    is VideoDownloadOperationSnapshot.Active -> snapshot.attempt.phase == VideoDownloadAttemptPhase.Paused
                    is VideoDownloadOperationSnapshot.Completed,
                    VideoDownloadOperationSnapshot.Missing,
                    -> false
                }
                if (durablyPaused) {
                    runtime.cancelScheduledExecution(operationId)
                    resumeScheduled = false
                    resumeRejection = null
                    refreshInternal(loadOptionsWhenIdle = false)
                } else {
                    refreshInternal(loadOptionsWhenIdle = false)
                    if (
                        state.operationId != null &&
                        state.phase != VideoDownloadProductPhase.Downloaded &&
                        state.phase != VideoDownloadProductPhase.CleanupRequired &&
                        state.phase != VideoDownloadProductPhase.Error
                    ) {
                        state = state.copy(
                            phase = VideoDownloadProductPhase.Error,
                            detail = "无法暂停视频下载。",
                            diagnostic = pauseResult.toString(),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    detail = "无法暂停视频下载。",
                    diagnostic = error.toString(),
                )
            }
        }
    }

    fun resume(): Job = scope.launch {
        commandMutex.withLock {
            val operationId = trackedOperationId ?: return@withLock
            if (state.phase != VideoDownloadProductPhase.Paused && state.phase != VideoDownloadProductPhase.ResumeRejected) {
                return@withLock
            }
            try {
                when (val result = runtime.scheduleResume(operationId)) {
                    is VideoDownloadScheduleResult.Scheduled,
                    is VideoDownloadScheduleResult.AlreadyScheduled,
                    -> {
                        resumeRejection = null
                        resumeScheduled = true
                    }
                    is VideoDownloadScheduleResult.Rejected -> {
                        resumeRejection = result
                        resumeScheduled = false
                    }
                }
                refreshInternal(loadOptionsWhenIdle = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                resumeScheduled = false
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    detail = "无法恢复视频下载。",
                    diagnostic = error.toString(),
                )
            }
        }
    }

    fun cancel(): Job = scope.launch {
        commandMutex.withLock {
            val operationId = trackedOperationId ?: return@withLock
            try {
                runtime.cancel(operationId)
                trackedOperationId = null
                startRejection = null
                resumeRejection = null
                resumeScheduled = false
                refreshInternal(loadOptionsWhenIdle = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    detail = "无法取消视频下载。",
                    diagnostic = error.toString(),
                )
            }
        }
    }

    private suspend fun admitAndSchedule(
        video: Video,
        option: ExactRenditionOption,
        onInitialScheduleAccepted: () -> Unit,
    ) {
        try {
            if (!option.enabled || option.rendition.backend != backend) return
            if (backend == KugouBackend.LITE) {
                val downloads = liteDownloads ?: return
                when (val authorized = downloads.authorize(option.rendition)) {
                    is RemoteDataResult.Failure -> {
                        optionsLoaded = false
                        state = state.copy(
                            phase = VideoDownloadProductPhase.Error,
                            detail = "无法确认当前下载权限，请重试。",
                            diagnostic = authorized.error.toString(),
                        )
                        return
                    }
                    is RemoteDataResult.Success -> Unit
                }
            }
            val admitted = runtime.admit(
                rendition = option.rendition,
                presentation = VideoDownloadPresentation(video.title, video.durationMs),
                nowEpochMillis = nowEpochMillis(),
            )
            trackedOperationId = admitted.operationId
            startRejection = null
            resumeRejection = null
            resumeScheduled = false
            state = projectActive(admitted)
            applyInitialSchedule(admitted.operationId, runtime.schedule(admitted.operationId), onInitialScheduleAccepted)
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            if (trackedOperationId == null) {
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    operationId = null,
                    detail = "无法创建视频下载。",
                    diagnostic = error.toString(),
                )
            } else {
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    detail = "无法启动视频下载。",
                    diagnostic = error.toString(),
                )
            }
        }
    }

    private suspend fun applyInitialSchedule(
        operationId: VideoDownloadOperationId,
        result: VideoDownloadScheduleResult,
        onInitialScheduleAccepted: () -> Unit,
    ) {
        when (result) {
            is VideoDownloadScheduleResult.Scheduled,
            is VideoDownloadScheduleResult.AlreadyScheduled,
            -> {
                startRejection = null
                refreshInternal(loadOptionsWhenIdle = false)
                try {
                    onInitialScheduleAccepted()
                } catch (_: RuntimeException) {
                    // Notification-permission orchestration is deliberately non-blocking for Download truth.
                }
            }
            is VideoDownloadScheduleResult.Rejected -> {
                startRejection = result
                trackedOperationId = operationId
                refreshInternal(loadOptionsWhenIdle = false)
            }
        }
    }

    private suspend fun refreshInternal(loadOptionsWhenIdle: Boolean) {
        val videoRef = currentVideo?.remoteRef ?: run {
            state = VideoDownloadProductState()
            stopPolling()
            return
        }

        val durable = try {
            runtime.loadState()
        } catch (error: RuntimeException) {
            state = state.copy(
                phase = VideoDownloadProductPhase.Error,
                detail = "无法读取视频下载状态。",
                diagnostic = error.toString(),
            )
            stopPolling()
            return
        }
        val active = durable.activeAttemptsById.values.filter {
            it.identity.videoRef == videoRef && it.identity.rendition.backend == backend
        }
        val completed = try {
            durable.completedById.values
                .filter {
                    it.identity.videoRef == videoRef && it.identity.rendition.backend == backend
                }
                .filterNot { runtime.invalidateIfAssetMissing(it) }
        } catch (error: Exception) {
            state = state.copy(
                phase = VideoDownloadProductPhase.Error,
                detail = "无法核对已下载视频文件。",
                diagnostic = error.toString(),
            )
            stopPolling()
            return
        }
        val candidateOperationIds = buildSet {
            active.forEach { add(it.operationId) }
            completed.forEach { add(it.operationId) }
        }

        if (candidateOperationIds.size > 1) {
            trackedOperationId = null
            clearOperationTransientState()
            state = state.copy(
                videoRef = videoRef,
                phase = VideoDownloadProductPhase.Ambiguous,
                operationId = null,
                progress = null,
                detail = "发现多个当前视频下载操作，已停止自动选择。",
                schedulingRejection = null,
                diagnostic = null,
            )
            stopPolling()
            return
        }

        candidateOperationIds.singleOrNull()?.let { operationId ->
            if (trackedOperationId != null && trackedOperationId != operationId) {
                clearOperationTransientState()
            }
            val snapshot = try {
                runtime.snapshot(operationId)
            } catch (error: RuntimeException) {
                state = state.copy(
                    phase = VideoDownloadProductPhase.Error,
                    detail = "无法读取视频下载状态。",
                    diagnostic = error.toString(),
                )
                return
            }
            when (snapshot) {
                is VideoDownloadOperationSnapshot.Active -> {
                    if (snapshot.attempt.identity.videoRef == videoRef) {
                        trackedOperationId = operationId
                        if (snapshot.attempt.phase != VideoDownloadAttemptPhase.Ready) startRejection = null
                        if (snapshot.attempt.phase != VideoDownloadAttemptPhase.Paused) {
                            resumeScheduled = false
                            resumeRejection = null
                        }
                        state = projectActive(snapshot.attempt)
                        updatePolling()
                        return
                    }
                }
                is VideoDownloadOperationSnapshot.Completed -> {
                    if (snapshot.completed.identity.videoRef == videoRef) {
                        trackedOperationId = operationId
                        clearOperationTransientState()
                        state = projectCompleted(snapshot.completed)
                        stopPolling()
                        return
                    }
                }
                VideoDownloadOperationSnapshot.Missing -> Unit
            }
        }

        trackedOperationId = null
        clearOperationTransientState()
        stopPolling()
        if (loadOptionsWhenIdle && !optionsLoaded) loadExactOptions(videoRef) else {
            state = state.copy(
                videoRef = videoRef,
                phase = idlePhaseForOptions(state.options),
                operationId = null,
                progress = null,
                detail = null,
                schedulingRejection = null,
                diagnostic = null,
            )
        }
    }

    private fun clearOperationTransientState() {
        startRejection = null
        resumeRejection = null
        resumeScheduled = false
    }

    private suspend fun loadExactOptions(videoRef: RemoteCatalogRef) {
        if (backend == KugouBackend.LITE) {
            val hash = liteSearchMvHash
            val downloads = liteDownloads
            if (hash == null || downloads == null) {
                optionsLoaded = true
                state = VideoDownloadProductState(videoRef = videoRef, detail = "缺少当前 Lite 视频下载信息。")
                return
            }
            when (val result = downloads.loadOptions(videoRef, hash)) {
                is RemoteDataResult.Success -> {
                    optionsLoaded = true
                    state = VideoDownloadProductState(
                        videoRef = videoRef, phase = idlePhaseForOptions(result.value), options = result.value,
                    )
                }
                is RemoteDataResult.Failure -> {
                    optionsLoaded = false
                    state = VideoDownloadProductState(
                        videoRef = videoRef, phase = VideoDownloadProductPhase.Error,
                        detail = "无法获取视频下载选项。", diagnostic = result.error.toString(),
                    )
                }
            }
            return
        }
        val songRef = currentRelationSongRef
        if (songRef == null) {
            optionsLoaded = true
            state = state.copy(
                videoRef = videoRef,
                phase = VideoDownloadProductPhase.Unavailable,
                options = emptyList(),
                operationId = null,
                progress = null,
                detail = null,
                schedulingRejection = null,
                diagnostic = null,
            )
            return
        }
        val result = try {
            relationRepository.loadRelations(listOf(songRef))
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            optionsLoaded = false
            state = state.copy(
                videoRef = videoRef,
                phase = VideoDownloadProductPhase.Error,
                operationId = null,
                progress = null,
                detail = "无法获取视频下载选项。",
                schedulingRejection = null,
                diagnostic = error.toString(),
            )
            return
        }
        when (result) {
            is RemoteDataResult.Failure -> {
                optionsLoaded = false
                state = state.copy(
                    videoRef = videoRef,
                    phase = VideoDownloadProductPhase.Error,
                    operationId = null,
                    progress = null,
                    detail = "无法获取视频下载选项。",
                    schedulingRejection = null,
                    diagnostic = result.error.toString(),
                )
            }
            is RemoteDataResult.Success -> {
                val batch = result.value
                val hasExactRelation = batch.relationsFor(songRef).any { it.videoRef == videoRef }
                val candidates = if (hasExactRelation) batch.renditionCandidatesFor(videoRef) else emptyList()
                val options = VideoDownloadRenditionOptions.project(videoRef, candidates)
                optionsLoaded = true
                state = state.copy(
                    videoRef = videoRef,
                    phase = idlePhaseForOptions(options),
                    options = options,
                    operationId = null,
                    progress = null,
                    detail = null,
                    schedulingRejection = null,
                    diagnostic = null,
                )
            }
        }
    }

    private fun projectActive(attempt: VideoDownloadAttempt): VideoDownloadProductState {
        val phase = when (attempt.phase) {
            VideoDownloadAttemptPhase.Ready -> if (startRejection != null) {
                VideoDownloadProductPhase.StartRejected
            } else {
                VideoDownloadProductPhase.Ready
            }
            VideoDownloadAttemptPhase.Resolving -> VideoDownloadProductPhase.Resolving
            VideoDownloadAttemptPhase.Paused -> when {
                resumeRejection != null -> VideoDownloadProductPhase.ResumeRejected
                resumeScheduled -> VideoDownloadProductPhase.ResumeScheduled
                else -> VideoDownloadProductPhase.Paused
            }
            VideoDownloadAttemptPhase.CleanupRequired -> VideoDownloadProductPhase.CleanupRequired
            VideoDownloadAttemptPhase.FailedSource,
            VideoDownloadAttemptPhase.FailedTransfer,
            VideoDownloadAttemptPhase.FailedPublish,
            -> VideoDownloadProductPhase.Error
            VideoDownloadAttemptPhase.TransferInProgress,
            VideoDownloadAttemptPhase.TransferBytesComplete,
            VideoDownloadAttemptPhase.PublishingIntent,
            VideoDownloadAttemptPhase.MediaStorePending,
            VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            -> VideoDownloadProductPhase.Downloading
        }
        val detail = when (phase) {
            VideoDownloadProductPhase.StartRejected -> startRejection?.userFacingDetail("系统暂时无法启动下载")
            VideoDownloadProductPhase.ResumeRejected -> resumeRejection?.userFacingDetail("系统暂时无法恢复下载")
            VideoDownloadProductPhase.CleanupRequired -> "下载清理尚未完成。"
            VideoDownloadProductPhase.Error -> "视频下载遇到错误。"
            else -> null
        }
        val rejection = when (phase) {
            VideoDownloadProductPhase.StartRejected -> startRejection
            VideoDownloadProductPhase.ResumeRejected -> resumeRejection
            else -> null
        }
        return state.copy(
            videoRef = attempt.identity.videoRef,
            phase = phase,
            operationId = attempt.operationId,
            progress = attempt.progressProjection(),
            detail = detail,
            schedulingRejection = rejection?.reason,
            diagnostic = rejection?.diagnostic() ?: attempt.failureDetail,
        )
    }

    private fun projectCompleted(completed: CompletedVideoDownload): VideoDownloadProductState = state.copy(
        videoRef = completed.identity.videoRef,
        phase = VideoDownloadProductPhase.Downloaded,
        operationId = completed.operationId,
        progress = VideoDownloadProductProgress(
            bytesStored = completed.asset.byteSize,
            expectedTotalBytes = completed.identity.expectedTotalBytes ?: completed.asset.byteSize,
            fraction = 1f,
        ),
        detail = null,
        schedulingRejection = null,
        diagnostic = null,
    )

    private fun updatePolling() {
        val interval = pollingIntervalMillis?.takeIf { it > 0L } ?: return
        if (state.operationId == null || state.phase == VideoDownloadProductPhase.Downloaded) {
            stopPolling()
            return
        }
        if (pollingJob?.isActive == true) return
        pollingJob = scope.launch {
            while (isActive) {
                delay(interval)
                commandMutex.withLock { refreshInternal(loadOptionsWhenIdle = true) }
                if (state.operationId == null || state.phase == VideoDownloadProductPhase.Downloaded) break
            }
        }
    }

    private fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    override fun onCleared() {
        stopPolling()
        super.onCleared()
    }

    companion object {
        private const val DEFAULT_POLLING_INTERVAL_MILLIS = 750L

        fun productionFactory(
            context: Context,
            relationRepository: VideoRelationRepository,
            backend: KugouBackend = KugouBackend.STANDARD,
            liteSearchMvHash: String? = null,
        ): ViewModelProvider.Factory {
            val applicationContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(VideoDownloadProductOwner::class.java))
                    return VideoDownloadProductOwner(
                        relationRepository = relationRepository,
                        runtime = ProductionVideoDownloadProductRuntime(applicationContext),
                        backend = backend,
                        liteDownloads = ProductionVideoDownloadGraph.get(applicationContext).liteDownloads,
                        liteSearchMvHash = liteSearchMvHash,
                    ) as T
                }
            }
        }
    }
}

private fun idlePhaseForOptions(options: List<ExactRenditionOption>): VideoDownloadProductPhase =
    if (options.isEmpty()) VideoDownloadProductPhase.Unavailable else VideoDownloadProductPhase.Available

private fun VideoDownloadAttempt.progressProjection(): VideoDownloadProductProgress? {
    if (phase == VideoDownloadAttemptPhase.Resolving) return null
    val checkpoint = partial ?: return if (phase == VideoDownloadAttemptPhase.TransferInProgress) {
        VideoDownloadProductProgress()
    } else {
        null
    }
    val total = identity.expectedTotalBytes?.takeIf { it > 0L }
    val fraction = total?.let { checkpoint.bytesStored.toDouble().div(it.toDouble()).coerceIn(0.0, 1.0).toFloat() }
    return VideoDownloadProductProgress(
        bytesStored = checkpoint.bytesStored,
        expectedTotalBytes = total,
        fraction = fraction,
    )
}

private fun VideoDownloadScheduleResult.Rejected.userFacingDetail(prefix: String): String = "$prefix，请重试。"

private fun VideoDownloadScheduleResult.Rejected.diagnostic(): String = buildString {
    append(reason.name)
    detail?.takeIf(String::isNotBlank)?.let { append(": ").append(it) }
}

internal fun shouldAutoRequestVideoDownloadNotificationPermission(
    permissionGranted: Boolean,
    attemptedThisSession: Boolean,
): Boolean = !permissionGranted && !attemptedThisSession

internal fun tryAutoRequestVideoDownloadNotificationPermission(
    permissionGranted: Boolean,
    attemptedThisSession: Boolean,
    setAttemptedThisSession: (Boolean) -> Unit,
    launchRequest: () -> Unit,
) {
    if (!shouldAutoRequestVideoDownloadNotificationPermission(permissionGranted, attemptedThisSession)) return
    setAttemptedThisSession(true)
    try {
        launchRequest()
    } catch (error: RuntimeException) {
        setAttemptedThisSession(false)
        throw error
    }
}
