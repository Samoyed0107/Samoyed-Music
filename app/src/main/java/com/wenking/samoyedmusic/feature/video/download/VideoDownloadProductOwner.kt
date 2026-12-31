package com.wenking.samoyedmusic.feature.video.download

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeClient
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.video.StandardMvProductRole
import com.wenking.samoyedmusic.feature.video.StandardMvRoleResolution
import com.wenking.samoyedmusic.feature.video.VideoDetailRepository
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.defaultVideoDetailRepository
import com.wenking.samoyedmusic.feature.video.resolveStandardMvRole
import com.wenking.samoyedmusic.feature.video.standardMvDisabledPlaceholder
import com.wenking.samoyedmusic.feature.video.standardMvRoleFor
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadAssetInspector
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.platform.ProductionVideoDownloadGraph
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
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

    override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
        runtime.repository.getAttemptByOperationId(operationId)?.let {
            runtime.lifecycleCoordinator.prepareExplicitLiteRetry(it.managedVideoDownloadId, System.currentTimeMillis())
        }
        return scheduler.scheduleResume(operationId)
    }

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
    private val standardPrivileges: StandardMvPrivilegeGateway? = null,
    private val detailRepository: VideoDetailRepository? = null,
) : ViewModel() {
    private val commandMutex = Mutex()
    private val scope: CoroutineScope get() = requestScope ?: viewModelScope
    private var currentVideo: Video? = null
    private var currentRelationSongRef: RemoteCatalogRef? = null
    private var trackedOperationId: VideoDownloadOperationId? = null
    private var completedStandardRenditions: Set<VideoDownloadRenditionIdentity> = emptySet()
    private var optionsLoaded = false
    private var startRejection: VideoDownloadScheduleResult.Rejected? = null
    private var resumeRejection: VideoDownloadScheduleResult.Rejected? = null
    private var resumeScheduled = false
    private var pollingJob: Job? = null
    private var pollingStopRequestedAfterRefresh = false

    var state by mutableStateOf(VideoDownloadProductState())
        private set

    val canRetryOptions: Boolean
        get() = state.operationId == null && (
            ((backend == KugouBackend.LITE || standardPrivileges != null) &&
                state.phase == VideoDownloadProductPhase.Error) ||
                ((backend == KugouBackend.LITE || standardPrivileges != null) &&
                    state.options.none { it.enabled } &&
                    state.options.any {
                        it.disabledReason in setOf(
                            "下载授权状态暂未验证",
                            "下载授权已过期，请刷新后重试",
                        )
                    })
            )

    val canRetryActiveFailure: Boolean
        get() = state.operationId != null && state.phase == VideoDownloadProductPhase.Error

    fun open(video: Video, relationSongRef: RemoteCatalogRef?): Job = scope.launch {
        commandMutex.withLock {
            if (currentVideo?.remoteRef != video.remoteRef) {
                trackedOperationId = null
                completedStandardRenditions = emptySet()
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
        commandMutex.withLock {
            if ((backend == KugouBackend.LITE || standardPrivileges != null) && trackedOperationId == null) {
                optionsLoaded = false
            }
            refreshInternal(loadOptionsWhenIdle = true)
        }
    }

    fun download(onInitialScheduleAccepted: () -> Unit = {}): Job = scope.launch {
        commandMutex.withLock {
            val video = currentVideo ?: return@withLock
            if (trackedOperationId != null || state.phase == VideoDownloadProductPhase.Ambiguous) return@withLock
            if (standardPrivileges != null) {
                loadExactOptions(video.remoteRef)
                if (state.phase == VideoDownloadProductPhase.Error) return@withLock
                if (state.options.none { it.enabled }) {
                    state = state.copy(phase = idlePhaseForOptions(state.options), detail = null)
                    return@withLock
                }
            }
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

    fun retryActiveFailure(): Job = resume()

    fun resume(): Job = scope.launch {
        commandMutex.withLock {
            val operationId = trackedOperationId ?: return@withLock
            if (state.phase != VideoDownloadProductPhase.Paused &&
                state.phase != VideoDownloadProductPhase.ResumeRejected &&
                state.phase != VideoDownloadProductPhase.Error
            ) {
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
            } else if (standardPrivileges != null) {
                val privileges = standardPrivileges
                val role = standardMvRoleFor(option.rendition)
                val hash = option.rendition.providerHash?.trim()?.lowercase()
                    ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
                if (role == null || hash == null) {
                    state = state.copy(
                        phase = VideoDownloadProductPhase.Error,
                        detail = "下载授权状态暂未验证",
                    )
                    return
                }
                val authority = privileges.check(
                    video.remoteRef.nativeId,
                    role.level,
                    hash,
                    StandardMvBehavior.DOWNLOAD,
                )
                if (authority.decision != StandardMvDecision.GRANTED || !privileges.isCurrent(authority)) {
                    val reason = authority.downloadDisabledReason()
                    val staleBatch = !privileges.isCurrent(authority) ||
                        authority.decision == StandardMvDecision.AUTH_REQUIRED ||
                        authority.decision == StandardMvDecision.STALE_SESSION
                    state = state.copy(
                        phase = VideoDownloadProductPhase.ChoosingRendition,
                        options = state.options.map { current ->
                            if (current == option || (staleBatch && current.rendition.providerHash != null))
                                current.copy(enabled = false, disabledReason = if (staleBatch) "下载授权状态暂未验证" else reason)
                            else current
                        },
                        detail = reason,
                    )
                    return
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
        if (standardPrivileges != null) {
            val completedByRendition = completed.groupBy {
                it.identity.rendition.standardExactResourceProjection()
            }
            val duplicateCompletedRendition = completedByRendition.values.any { it.size > 1 }
            val overlapsActiveRendition = active.any {
                it.identity.rendition.standardExactResourceProjection() in completedByRendition
            }
            if (duplicateCompletedRendition || overlapsActiveRendition) {
                completedStandardRenditions = emptySet()
                trackedOperationId = null
                clearOperationTransientState()
                state = state.copy(
                    videoRef = videoRef,
                    phase = VideoDownloadProductPhase.Ambiguous,
                    operationId = null,
                    progress = null,
                    detail = "发现同一清晰度的重复下载操作，已停止自动选择。",
                    schedulingRejection = null,
                    diagnostic = null,
                )
                stopPolling()
                return
            }
            completedStandardRenditions = completedByRendition.keys
        }
        val candidateOperationIds = buildSet {
            active.forEach { add(it.operationId) }
            if (standardPrivileges == null) completed.forEach { add(it.operationId) }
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
        stopPollingAfterCurrentRefresh()
        if (loadOptionsWhenIdle && !optionsLoaded) loadExactOptions(videoRef) else {
            val idleOptions = markCompletedStandardOptions(state.options)
            state = state.copy(
                videoRef = videoRef,
                phase = idlePhaseForOptions(idleOptions),
                options = idleOptions,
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
            val nativeDetails = detailRepository
            if (nativeDetails == null) {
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
            val detailResult = try {
                nativeDetails.loadDetail(videoRef)
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                optionsLoaded = false
                state = state.copy(
                    videoRef = videoRef,
                    phase = VideoDownloadProductPhase.Error,
                    options = emptyList(),
                    operationId = null,
                    progress = null,
                    detail = "无法获取视频下载选项。",
                    schedulingRejection = null,
                    diagnostic = error.toString(),
                )
                return
            }
            when (detailResult) {
                is RemoteDataResult.Failure -> {
                    optionsLoaded = false
                    state = state.copy(
                        videoRef = videoRef,
                        phase = VideoDownloadProductPhase.Error,
                        options = emptyList(),
                        operationId = null,
                        progress = null,
                        detail = "无法获取视频下载选项。",
                        schedulingRejection = null,
                        diagnostic = detailResult.error.toString(),
                    )
                }
                is RemoteDataResult.Success -> {
                    evaluateStandardDownloadOptions(videoRef, detailResult.value.renditionCandidates)
                }
            }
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
                options = emptyList(),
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
                    options = emptyList(),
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
                evaluateStandardDownloadOptions(videoRef, candidates)
            }
        }
    }

    private suspend fun evaluateStandardDownloadOptions(
        videoRef: RemoteCatalogRef,
        candidates: List<VideoRendition>,
    ) {
        val observedAuthorities = mutableListOf<StandardMvPrivilegeResult>()
        var options = if (standardPrivileges != null) {
            StandardMvProductRole.entries.map { role ->
                when (val resolved = resolveStandardMvRole(videoRef, role, candidates)) {
                    is StandardMvRoleResolution.Absent -> ExactRenditionOption(
                        label = role.productLabel,
                        rendition = standardMvDisabledPlaceholder(videoRef, role),
                        enabled = false,
                        disabledReason = "该视频不提供此清晰度",
                    )
                    is StandardMvRoleResolution.Invalid -> ExactRenditionOption(
                        label = role.productLabel,
                        rendition = standardMvDisabledPlaceholder(videoRef, role),
                        enabled = false,
                        disabledReason = "下载授权状态暂未验证",
                    )
                    is StandardMvRoleResolution.Present -> {
                        val hash = requireNotNull(resolved.rendition.providerHash)
                        val authority = try {
                            standardPrivileges.check(
                                videoRef.nativeId,
                                role.level,
                                hash,
                                StandardMvBehavior.DOWNLOAD,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: RuntimeException) {
                            null
                        }
                        authority?.let(observedAuthorities::add)
                        val granted = authority?.decision == StandardMvDecision.GRANTED &&
                            standardPrivileges.isCurrent(authority)
                        ExactRenditionOption(
                            label = role.productLabel,
                            rendition = resolved.rendition,
                            enabled = granted,
                            disabledReason = if (granted) null
                            else authority?.downloadDisabledReason() ?: "下载授权状态暂未验证",
                        )
                    }
                }
            }
        } else {
            VideoDownloadRenditionOptions.project(videoRef, candidates)
        }
        // A later request may discover session replacement after an earlier grant.
        // Validate the whole published batch at the final non-suspending boundary.
        if (standardPrivileges != null && observedAuthorities.any {
                !standardPrivileges.isCurrent(it) ||
                    it.decision == StandardMvDecision.AUTH_REQUIRED ||
                    it.decision == StandardMvDecision.STALE_SESSION
            }
        ) {
            options = options.map { option ->
                if (option.rendition.providerHash != null) {
                    option.copy(enabled = false, disabledReason = "下载授权状态暂未验证")
                } else option
            }
        }
        options = markCompletedStandardOptions(options)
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

    private fun markCompletedStandardOptions(
        options: List<ExactRenditionOption>,
    ): List<ExactRenditionOption> {
        if (standardPrivileges == null || completedStandardRenditions.isEmpty()) return options
        return options.map { option ->
            if (
                VideoDownloadRenditionIdentity.from(option.rendition)
                    .standardExactResourceProjection() in completedStandardRenditions
            ) {
                option.copy(enabled = false, disabledReason = "已下载")
            } else {
                option
            }
        }
    }

    private fun idlePhaseForOptions(options: List<ExactRenditionOption>): VideoDownloadProductPhase = when {
        options.isEmpty() -> VideoDownloadProductPhase.Unavailable
        standardPrivileges == null -> VideoDownloadProductPhase.Available
        options.size == StandardMvProductRole.entries.size &&
            options.all { !it.enabled && it.disabledReason == "已下载" } ->
            VideoDownloadProductPhase.Downloaded
        options.any { it.enabled } -> VideoDownloadProductPhase.Available
        else -> VideoDownloadProductPhase.Unavailable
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
        pollingStopRequestedAfterRefresh = false
        pollingJob = scope.launch {
            val currentPollingJob = coroutineContext[Job]
            try {
                while (isActive && !pollingStopRequestedAfterRefresh) {
                    delay(interval)
                    if (pollingStopRequestedAfterRefresh) break
                    commandMutex.withLock { refreshInternal(loadOptionsWhenIdle = true) }
                    if (
                        pollingStopRequestedAfterRefresh ||
                        state.operationId == null ||
                        state.phase == VideoDownloadProductPhase.Downloaded
                    ) break
                }
            } finally {
                if (pollingJob === currentPollingJob) {
                    pollingJob = null
                    pollingStopRequestedAfterRefresh = false
                }
            }
        }
    }

    private suspend fun stopPollingAfterCurrentRefresh() {
        val activePollingJob = pollingJob
        if (
            activePollingJob?.isActive == true &&
            currentCoroutineContext()[Job] === activePollingJob
        ) {
            pollingStopRequestedAfterRefresh = true
        } else {
            stopPolling()
        }
    }

    private fun stopPolling() {
        pollingStopRequestedAfterRefresh = false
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
            val standardPrivileges = if (backend == KugouBackend.STANDARD) {
                val application = applicationContext as? Application
                    ?: error("Standard MV download requires Application context.")
                StandardMvPrivilegeClient(ProductionAuthRuntime.production(application))
            } else {
                null
            }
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
                        standardPrivileges = standardPrivileges,
                        detailRepository = if (backend == KugouBackend.STANDARD) defaultVideoDetailRepository() else null,
                    ) as T
                }
            }
        }
    }
}

private fun com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult.downloadDisabledReason(): String =
    when (decision) {
        StandardMvDecision.DENIED,
        StandardMvDecision.DOWNGRADED,
        StandardMvDecision.PROVIDER_REJECTED,
        -> "当前账户无此清晰度下载权限"
        StandardMvDecision.GRANTED,
        StandardMvDecision.UNKNOWN,
        StandardMvDecision.INVALID_RESPONSE,
        StandardMvDecision.STALE_SESSION,
        StandardMvDecision.TRANSPORT_ERROR,
        StandardMvDecision.AUTH_REQUIRED,
        StandardMvDecision.ROUTE_REJECTED,
        -> "下载授权状态暂未验证"
    }

private fun VideoDownloadRenditionIdentity.standardExactResourceProjection(): VideoDownloadRenditionIdentity =
    if (backend == KugouBackend.STANDARD && containerFamily == null) {
        copy(containerFamily = "mp4")
    } else {
        this
    }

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

// Below API 33 a disabled notification channel is a settings choice, not a runtime permission.
internal fun hasVideoDownloadNotificationRuntimePermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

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
