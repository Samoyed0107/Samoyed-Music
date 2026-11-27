package com.wenking.samoyedmusic.feature.video.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadPlatformRoute
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleRejection
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadProductOwnerTest {
    @Test
    fun zeroOneAndManyExactOptionsProjectUnavailableDirectAndChooserWithoutEarlyAdmission() = runBlocking {
        val unsupported = rendition(codec = "VP9_UNSUPPORTED", hash = "vp9")
        val one = rendition(hash = "one")
        val two = rendition(width = 1920, height = 1080, hash = "two")

        val zeroRuntime = FakeRuntime()
        val zero = owner(zeroRuntime, listOf(unsupported), this)
        zero.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Unavailable, zero.state.phase)

        val oneRuntime = FakeRuntime()
        val oneOwner = owner(oneRuntime, listOf(one), this)
        oneOwner.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Available, oneOwner.state.phase)
        oneOwner.download().join()
        assertEquals(1, oneRuntime.admitted.size)
        assertSame(one, oneRuntime.admitted.single())

        val manyRuntime = FakeRuntime()
        val many = owner(manyRuntime, listOf(one, two), this)
        many.open(VIDEO, SONG).join()
        many.download().join()
        assertEquals(VideoDownloadProductPhase.ChoosingRendition, many.state.phase)
        assertTrue(manyRuntime.admitted.isEmpty())
        val selected = many.state.options.first { it.rendition === two }
        many.selectRendition(selected).join()
        assertSame(two, manyRuntime.admitted.single())
        assertEquals(
            VideoDownloadIdentity.from(two, two.filesize),
            manyRuntime.persistentState.activeAttemptsById.values.single().identity,
        )
    }

    @Test
    fun admissionBindsStableOperationBeforeSchedulingAndPermissionCallbackRunsAfterAcceptedSchedule() = runBlocking {
        val events = mutableListOf<String>()
        val runtime = FakeRuntime(events = events)
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()

        owner.download { events += "permission" }.join()

        assertEquals(listOf("admit", "schedule:${OPERATION.value}", "permission"), events)
        assertEquals(OPERATION, owner.state.operationId)
        assertEquals(VideoDownloadProductPhase.Ready, owner.state.phase)
    }

    @Test
    fun permissionLauncherFailureResetsTransientGuardWithoutCorruptingAcceptedDownload() = runBlocking {
        var attemptedThisSession = false
        val runtime = FakeRuntime()
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()

        owner.download {
            tryAutoRequestVideoDownloadNotificationPermission(
                permissionGranted = false,
                attemptedThisSession = attemptedThisSession,
                setAttemptedThisSession = { attemptedThisSession = it },
                launchRequest = { throw IllegalStateException("permission launcher unavailable") },
            )
        }.join()

        assertFalse(attemptedThisSession)
        assertEquals(1, runtime.admitted.size)
        assertEquals(1, runtime.scheduleCalls)
        assertEquals(OPERATION, owner.state.operationId)
        assertEquals(VideoDownloadProductPhase.Ready, owner.state.phase)
    }

    @Test
    fun notificationPermissionPolicyRequestsOnceThenSuppressesRepeatAfterDenialAndWhenGranted() {
        assertTrue(shouldAutoRequestVideoDownloadNotificationPermission(permissionGranted = false, attemptedThisSession = false))
        assertFalse(shouldAutoRequestVideoDownloadNotificationPermission(permissionGranted = true, attemptedThisSession = false))
        assertFalse(shouldAutoRequestVideoDownloadNotificationPermission(permissionGranted = false, attemptedThisSession = true))

        var attemptedThisSession = false
        var launches = 0
        tryAutoRequestVideoDownloadNotificationPermission(
            permissionGranted = false,
            attemptedThisSession = attemptedThisSession,
            setAttemptedThisSession = { attemptedThisSession = it },
            launchRequest = { launches += 1 },
        )
        assertTrue(attemptedThisSession)

        // A denial leaves Android not-granted and the transient session guard attempted.
        tryAutoRequestVideoDownloadNotificationPermission(
            permissionGranted = false,
            attemptedThisSession = attemptedThisSession,
            setAttemptedThisSession = { attemptedThisSession = it },
            launchRequest = { launches += 1 },
        )
        assertEquals(1, launches)
    }

    @Test
    fun twoAcceptedDownloadsInSameSessionAutoRequestNotificationPermissionOnlyOnceAfterDenial() = runBlocking {
        var attemptedThisSession = false
        var permissionLaunches = 0
        val permissionSideEffect = {
            tryAutoRequestVideoDownloadNotificationPermission(
                permissionGranted = false,
                attemptedThisSession = attemptedThisSession,
                setAttemptedThisSession = { attemptedThisSession = it },
                launchRequest = { permissionLaunches += 1 },
            )
        }

        val firstRuntime = FakeRuntime()
        val firstOwner = owner(firstRuntime, listOf(rendition()), this)
        firstOwner.open(VIDEO, SONG).join()
        firstOwner.download(permissionSideEffect).join()

        val secondRuntime = FakeRuntime()
        val secondOwner = owner(secondRuntime, listOf(rendition()), this)
        secondOwner.open(VIDEO, SONG).join()
        secondOwner.download(permissionSideEffect).join()

        assertEquals(1, firstRuntime.scheduleCalls)
        assertEquals(1, secondRuntime.scheduleCalls)
        assertEquals(1, permissionLaunches)
        assertTrue(attemptedThisSession)
    }

    @Test
    fun admissionFailureNeverSchedules() = runBlocking {
        val runtime = FakeRuntime(admissionFailure = IllegalStateException("disk unavailable"))
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()

        owner.download().join()

        assertEquals(VideoDownloadProductPhase.Error, owner.state.phase)
        assertEquals(0, runtime.scheduleCalls)
        assertNull(owner.state.operationId)
    }

    @Test
    fun scheduleRejectionRetainsSameOperationAndRetryStartNeverReadmits() = runBlocking {
        var permissionRequests = 0
        val runtime = FakeRuntime(
            scheduleResults = ArrayDeque(
                listOf(
                    VideoDownloadScheduleResult.Rejected(
                        VideoDownloadPlatformRoute.UserInitiatedJob,
                        VideoDownloadScheduleRejection.PlatformRejected,
                    ),
                    VideoDownloadScheduleResult.Rejected(
                        VideoDownloadPlatformRoute.UserInitiatedJob,
                        VideoDownloadScheduleRejection.JobIdCollision,
                    ),
                    VideoDownloadScheduleResult.AlreadyScheduled(VideoDownloadPlatformRoute.UserInitiatedJob),
                ),
            ),
        )
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        owner.download { permissionRequests += 1 }.join()
        assertEquals(VideoDownloadProductPhase.StartRejected, owner.state.phase)
        assertEquals(VideoDownloadScheduleRejection.PlatformRejected, owner.state.schedulingRejection)
        assertFalse(owner.state.detail.orEmpty().contains("PlatformRejected"))
        assertEquals(OPERATION, owner.state.operationId)
        assertEquals(0, permissionRequests)

        owner.retryStart { permissionRequests += 1 }.join()
        assertEquals(VideoDownloadProductPhase.StartRejected, owner.state.phase)
        assertEquals(VideoDownloadScheduleRejection.JobIdCollision, owner.state.schedulingRejection)
        assertFalse(owner.state.detail.orEmpty().contains("JobIdCollision"))
        assertEquals(OPERATION, owner.state.operationId)
        assertEquals(0, permissionRequests)
        owner.retryStart { permissionRequests += 1 }.join()

        assertEquals(1, runtime.admitted.size)
        assertEquals(3, runtime.scheduleCalls)
        assertEquals(listOf(OPERATION, OPERATION, OPERATION), runtime.scheduledOperations)
        assertEquals(VideoDownloadProductPhase.Ready, owner.state.phase)
        assertEquals(1, permissionRequests)
    }

    @Test
    fun rapidDuplicateDownloadCommandsSerializeAndTrackedOperationPreventsReadmission() = runBlocking {
        val runtime = FakeRuntime()
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()

        listOf(owner.download(), owner.download()).joinAll()

        assertEquals(1, runtime.admitted.size)
        assertEquals(1, runtime.scheduleCalls)
        assertEquals(OPERATION, owner.state.operationId)
    }

    @Test
    fun parentViewModelStoreReacquiresSameOwnerAndActionsConvergeAcrossSurfaces() = runBlocking {
        val runtime = FakeRuntime()
        val repository = relationRepository(listOf(rendition()))
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoDownloadProductOwner(
                relationRepository = repository,
                runtime = runtime,
                nowEpochMillis = { 99L },
                requestScope = this@runBlocking,
                pollingIntervalMillis = null,
            ) as T
        }

        val singleSurfaceOwner = ViewModelProvider(store, factory)[VideoDownloadProductOwner::class.java]
        singleSurfaceOwner.open(VIDEO, SONG).join()
        val fullscreenSurfaceOwner = ViewModelProvider(store, factory)[VideoDownloadProductOwner::class.java]
        assertSame(singleSurfaceOwner, fullscreenSurfaceOwner)

        singleSurfaceOwner.download().join()
        assertEquals(OPERATION, fullscreenSurfaceOwner.state.operationId)
        fullscreenSurfaceOwner.pause().join()
        assertEquals(VideoDownloadProductPhase.Paused, singleSurfaceOwner.state.phase)
        store.clear()
    }

    @Test
    fun pauseMutatesR1BeforePlatformCancellationAndResumeUsesOnlyResumeScheduler() = runBlocking {
        val events = mutableListOf<String>()
        val runtime = FakeRuntime(events = events)
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        owner.download().join()
        events.clear()

        owner.pause().join()
        assertEquals(listOf("pause:${OPERATION.value}", "cancel-scheduled:${OPERATION.value}"), events)
        assertEquals(VideoDownloadProductPhase.Paused, owner.state.phase)

        events.clear()
        owner.resume().join()
        assertEquals(listOf("schedule-resume:${OPERATION.value}"), events)
        assertEquals(1, runtime.resumeScheduleCalls)
        assertEquals(1, runtime.scheduleCalls)
        assertEquals(0, runtime.directResumeCalls)
    }

    @Test
    fun platformCancellationNeverRunsWhenDurablePauseWasNotEstablished() = runBlocking {
        val events = mutableListOf<String>()
        val runtime = FakeRuntime(events = events, pauseProducesDurablePaused = false)
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        owner.download().join()
        events.clear()

        owner.pause().join()

        assertEquals(listOf("pause:${OPERATION.value}"), events)
        assertEquals(VideoDownloadProductPhase.Error, owner.state.phase)
        assertEquals(OPERATION, owner.state.operationId)
    }

    @Test
    fun rejectedResumeRetainsPausedOperationAndRetryUsesSameResumeSchedulingPath() = runBlocking {
        val runtime = FakeRuntime(
            resumeResults = ArrayDeque(
                listOf(
                    VideoDownloadScheduleResult.Rejected(
                        VideoDownloadPlatformRoute.UserInitiatedJob,
                        VideoDownloadScheduleRejection.PlatformRejected,
                    ),
                    VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob),
                ),
            ),
        )
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        owner.download().join()
        owner.pause().join()

        owner.resume().join()
        assertEquals(VideoDownloadProductPhase.ResumeRejected, owner.state.phase)
        assertEquals(OPERATION, owner.state.operationId)
        owner.resume().join()

        assertEquals(2, runtime.resumeScheduleCalls)
        assertEquals(listOf(OPERATION, OPERATION), runtime.resumeScheduledOperations)
        assertEquals(1, runtime.admitted.size)
    }

    @Test
    fun productCancelUsesSharedHostSeamAndMissingAfterExternalCancelIsNotInventedAsDurableCancelled() = runBlocking {
        val runtime = FakeRuntime()
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        owner.download().join()

        owner.cancel().join()
        assertEquals(1, runtime.cancelCalls)
        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        assertNull(owner.state.operationId)

        owner.download().join()
        runtime.removeCurrentExternally()
        owner.refresh().join()
        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        assertFalse(owner.state.detail.orEmpty().contains("Cancelled", ignoreCase = true))
    }

    @Test
    fun completeSameVideoCandidateResolutionUnionsActiveAndCompletedAndDeduplicatesByOperationId() = runBlocking {
        val activeO1 = activeAttempt(rendition(hash = "active-o1"), OPERATION)
        val completedO1 = completedDownload(rendition(hash = "active-o1"), OPERATION)
        val completedO2 = completedDownload(rendition(hash = "completed-o2"), OPERATION_2)
        val completedO3 = completedDownload(rendition(hash = "completed-o3"), OPERATION_3)

        val activeAndCompleted = owner(
            FakeRuntime(initialState = durableState(active = listOf(activeO1), completed = listOf(completedO2))),
            listOf(rendition()),
            this,
        )
        activeAndCompleted.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Ambiguous, activeAndCompleted.state.phase)
        assertNull(activeAndCompleted.state.operationId)

        val activeAndManyCompleted = owner(
            FakeRuntime(initialState = durableState(active = listOf(activeO1), completed = listOf(completedO2, completedO3))),
            listOf(rendition()),
            this,
        )
        activeAndManyCompleted.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Ambiguous, activeAndManyCompleted.state.phase)

        val manyCompleted = owner(
            FakeRuntime(initialState = durableState(completed = listOf(completedO2, completedO3))),
            listOf(rendition()),
            this,
        )
        manyCompleted.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Ambiguous, manyCompleted.state.phase)

        val oneActive = owner(FakeRuntime(initialState = durableState(active = listOf(activeO1))), listOf(rendition()), this)
        oneActive.open(VIDEO, SONG).join()
        assertEquals(OPERATION, oneActive.state.operationId)
        assertEquals(VideoDownloadProductPhase.Ready, oneActive.state.phase)

        val oneCompleted = owner(FakeRuntime(initialState = durableState(completed = listOf(completedO2))), listOf(rendition()), this)
        oneCompleted.open(VIDEO, SONG).join()
        assertEquals(OPERATION_2, oneCompleted.state.operationId)
        assertEquals(VideoDownloadProductPhase.Downloaded, oneCompleted.state.phase)

        val sameOperationInBothSets = owner(
            FakeRuntime(initialState = durableState(active = listOf(activeO1), completed = listOf(completedO1))),
            listOf(rendition()),
            this,
        )
        sameOperationInBothSets.open(VIDEO, SONG).join()
        assertEquals(OPERATION, sameOperationInBothSets.state.operationId)
        assertFalse(sameOperationInBothSets.state.phase == VideoDownloadProductPhase.Ambiguous)
    }

    @Test
    fun authoritativeMissingCompletedAssetIsRetiredBeforeDownloadedStateIsProjected() = runBlocking {
        val completed = completedDownload(rendition(), OPERATION)
        val runtime = FakeRuntime(
            initialState = durableState(completed = listOf(completed)),
            missingCompletedOperations = setOf(OPERATION),
        )
        val owner = owner(runtime, listOf(rendition()), this)

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        assertNull(owner.state.operationId)
        assertTrue(runtime.persistentState.completedById.isEmpty())
    }

    @Test
    fun lateSecondSameVideoOperationMakesBoundOwnerAmbiguousAndBlocksAllOperationCommands() = runBlocking {
        val events = mutableListOf<String>()
        val runtime = FakeRuntime(
            initialState = durableState(active = listOf(activeAttempt(rendition(hash = "bound"), OPERATION))),
            events = events,
        )
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        assertEquals(OPERATION, owner.state.operationId)

        runtime.addCompleted(completedDownload(rendition(hash = "late"), OPERATION_2))
        owner.refresh().join()

        assertEquals(VideoDownloadProductPhase.Ambiguous, owner.state.phase)
        assertNull(owner.state.operationId)
        events.clear()
        owner.download().join()
        owner.retryStart().join()
        owner.pause().join()
        owner.resume().join()
        owner.cancel().join()
        val option = VideoDownloadRenditionOptions.project(VIDEO_REF, listOf(rendition())).single()
        owner.selectRendition(option).join()

        assertTrue(events.isEmpty())
        assertTrue(runtime.admitted.isEmpty())
        assertEquals(0, runtime.scheduleCalls)
        assertEquals(0, runtime.resumeScheduleCalls)
        assertEquals(0, runtime.cancelCalls)
    }

    @Test
    fun coldLookupUsesCanonicalVideoIdentityFailsClosedOnAmbiguityAndStableOperationSurvivesRekey() = runBlocking {
        val unrelated = activeAttempt(rendition(videoRef = OTHER_VIDEO_REF), OPERATION_2)
        val current = activeAttempt(rendition(hash = "old", filesize = null, container = null), OPERATION)
        val runtime = FakeRuntime(initialState = stateOf(unrelated, current))
        val owner = owner(runtime, listOf(rendition()), this)

        owner.open(VIDEO, SONG).join()
        assertEquals(OPERATION, owner.state.operationId)

        runtime.replaceCurrent(
            activeAttempt(
                rendition(hash = "old", filesize = 100L, container = "mp4"),
                OPERATION,
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partialBytes = 40L,
            ),
        )
        owner.refresh().join()
        assertEquals(OPERATION, owner.state.operationId)
        assertEquals(40L, owner.state.progress?.bytesStored)

        val ambiguousRuntime = FakeRuntime(
            initialState = stateOf(
                activeAttempt(rendition(hash = "a"), OPERATION),
                activeAttempt(rendition(hash = "b"), OPERATION_2),
            ),
        )
        val ambiguous = owner(ambiguousRuntime, listOf(rendition()), this)
        ambiguous.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Ambiguous, ambiguous.state.phase)
        ambiguous.download().join()
        assertTrue(ambiguousRuntime.admitted.isEmpty())
    }

    @Test
    fun durableProgressNeverFabricatesPercentageAndCompletedProjectsDownloaded() = runBlocking {
        val runtime = FakeRuntime(
            initialState = stateOf(
                activeAttempt(
                    rendition(filesize = 100L, container = "mp4"),
                    OPERATION,
                    phase = VideoDownloadAttemptPhase.TransferInProgress,
                    partialBytes = 25L,
                ),
            ),
        )
        val owner = owner(runtime, listOf(rendition()), this)
        owner.open(VIDEO, SONG).join()
        assertEquals(0.25f, owner.state.progress?.fraction)

        runtime.replaceCurrent(
            activeAttempt(
                rendition(filesize = null, container = null),
                OPERATION,
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partialBytes = 25L,
            ),
        )
        owner.refresh().join()
        assertEquals(25L, owner.state.progress?.bytesStored)
        assertNull(owner.state.progress?.fraction)

        runtime.replaceCurrent(
            activeAttempt(
                rendition(),
                OPERATION,
                phase = VideoDownloadAttemptPhase.TransferInProgress,
            ),
        )
        owner.refresh().join()
        assertNull(owner.state.progress?.bytesStored)
        assertNull(owner.state.progress?.fraction)

        runtime.replaceCurrent(activeAttempt(rendition(), OPERATION, phase = VideoDownloadAttemptPhase.Resolving))
        owner.refresh().join()
        assertNull(owner.state.progress?.fraction)

        runtime.completeCurrent()
        owner.refresh().join()
        assertEquals(VideoDownloadProductPhase.Downloaded, owner.state.phase)
        assertEquals(1f, owner.state.progress?.fraction)
        owner.download().join()
        assertTrue(runtime.admitted.isEmpty())
    }

    @Test
    fun repositoryAndProviderReadFailuresRemainTruthfulWithoutAdmission() = runBlocking {
        val repositoryFailureRuntime = FakeRuntime(loadStateFailure = IllegalStateException("repo-read"))
        val repositoryFailureOwner = owner(repositoryFailureRuntime, listOf(rendition()), this)
        repositoryFailureOwner.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Error, repositoryFailureOwner.state.phase)
        assertTrue(repositoryFailureOwner.state.diagnostic.orEmpty().contains("repo-read"))
        assertTrue(repositoryFailureRuntime.admitted.isEmpty())

        val providerFailureRuntime = FakeRuntime()
        val providerFailureOwner = owner(
            providerFailureRuntime,
            VideoRelationRepository { throw IllegalStateException("provider-read") },
            this,
        )
        providerFailureOwner.open(VIDEO, SONG).join()
        assertEquals(VideoDownloadProductPhase.Error, providerFailureOwner.state.phase)
        assertTrue(providerFailureOwner.state.diagnostic.orEmpty().contains("provider-read"))
        assertTrue(providerFailureRuntime.admitted.isEmpty())
    }

    private fun owner(
        runtime: FakeRuntime,
        candidates: List<VideoRendition>,
        scope: CoroutineScope,
    ) = owner(runtime, relationRepository(candidates), scope)

    private fun owner(
        runtime: FakeRuntime,
        relationRepository: VideoRelationRepository,
        scope: CoroutineScope,
    ) = VideoDownloadProductOwner(
        relationRepository = relationRepository,
        runtime = runtime,
        nowEpochMillis = { 99L },
        requestScope = scope,
        pollingIntervalMillis = null,
    )

    private fun relationRepository(candidates: List<VideoRendition>) = VideoRelationRepository { songRefs ->
        assertEquals(listOf(SONG), songRefs)
        RemoteDataResult.Success(
            VideoRelationBatch(
                relationsBySong = mapOf(SONG to listOf(SongVideoRelation(SONG, VIDEO_REF, providerOrder = 0))),
                renditionsByVideo = mapOf(VIDEO_REF to candidates),
                videosByRef = mapOf(VIDEO_REF to VIDEO),
            ),
        )
    }

    private fun rendition(
        videoRef: RemoteCatalogRef = VIDEO_REF,
        codec: String = "AVC_H264",
        width: Int = 1280,
        height: Int = 720,
        hash: String = "hash",
        filesize: Long? = 100L,
        container: String? = "mp4",
    ) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = codec,
        providerTier = "hd",
        width = width,
        height = height,
        bitrate = 1_000_000L,
        filesize = filesize,
        providerHash = hash,
        containerFamily = container,
    )

    private fun activeAttempt(
        rendition: VideoRendition,
        operationId: VideoDownloadOperationId,
        phase: VideoDownloadAttemptPhase = VideoDownloadAttemptPhase.Ready,
        partialBytes: Long? = null,
    ): VideoDownloadAttempt {
        val identity = VideoDownloadIdentity.from(rendition, rendition.filesize)
        val partial = partialBytes?.let {
            VideoDownloadPartialDescriptor(identity, identity.expectedTotalBytes, it)
        }
        return VideoDownloadAttempt(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs),
            partialPath = "C:/tmp/${identity.managedVideoDownloadId}.part",
            phase = phase,
            partial = partial,
            updatedAtEpochMillis = 1L,
        )
    }

    private fun completedDownload(
        rendition: VideoRendition,
        operationId: VideoDownloadOperationId,
    ): CompletedVideoDownload {
        val identity = VideoDownloadIdentity.from(rendition, rendition.filesize)
        val total = identity.expectedTotalBytes ?: 100L
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs),
            asset = VideoPublishedAsset("external_primary", 1L, "content://video/${operationId.value}", total),
            completedAtEpochMillis = 100L,
        )
    }

    private fun durableState(
        active: List<VideoDownloadAttempt> = emptyList(),
        completed: List<CompletedVideoDownload> = emptyList(),
    ) = VideoDownloadPersistentState(
        activeAttemptsById = active.associateBy(VideoDownloadAttempt::managedVideoDownloadId),
        completedById = completed.associateBy(CompletedVideoDownload::managedVideoDownloadId),
    )

    private fun stateOf(vararg attempts: VideoDownloadAttempt) = VideoDownloadPersistentState(
        activeAttemptsById = attempts.associateBy(VideoDownloadAttempt::managedVideoDownloadId),
    )

    private inner class FakeRuntime(
        initialState: VideoDownloadPersistentState = VideoDownloadPersistentState(),
        private val events: MutableList<String> = mutableListOf(),
        private val admissionFailure: RuntimeException? = null,
        private val loadStateFailure: RuntimeException? = null,
        private val pauseProducesDurablePaused: Boolean = true,
        private val scheduleResults: ArrayDeque<VideoDownloadScheduleResult> = ArrayDeque(),
        private val resumeResults: ArrayDeque<VideoDownloadScheduleResult> = ArrayDeque(),
        private val missingCompletedOperations: Set<VideoDownloadOperationId> = emptySet(),
    ) : VideoDownloadProductRuntime {
        var persistentState = initialState
        val admitted = mutableListOf<VideoRendition>()
        var scheduleCalls = 0
        var resumeScheduleCalls = 0
        var directResumeCalls = 0
        var cancelCalls = 0
        val scheduledOperations = mutableListOf<VideoDownloadOperationId>()
        val resumeScheduledOperations = mutableListOf<VideoDownloadOperationId>()

        override fun loadState(): VideoDownloadPersistentState {
            loadStateFailure?.let { throw it }
            return persistentState
        }

        override fun snapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot {
            persistentState.activeAttemptsById.values.singleOrNull { it.operationId == operationId }?.let {
                return VideoDownloadOperationSnapshot.Active(it)
            }
            persistentState.completedById.values.singleOrNull { it.operationId == operationId }?.let {
                return VideoDownloadOperationSnapshot.Completed(it)
            }
            return VideoDownloadOperationSnapshot.Missing
        }

        override fun invalidateIfAssetMissing(completed: CompletedVideoDownload): Boolean {
            if (completed.operationId !in missingCompletedOperations) return false
            persistentState = persistentState.copy(
                completedById = persistentState.completedById - completed.managedVideoDownloadId,
            )
            return true
        }

        override fun admit(
            rendition: VideoRendition,
            presentation: VideoDownloadPresentation,
            nowEpochMillis: Long,
        ): VideoDownloadAttempt {
            admissionFailure?.let { throw it }
            events += "admit"
            admitted += rendition
            val attempt = activeAttempt(rendition, OPERATION)
            persistentState = VideoDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt))
            return attempt
        }

        override fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
            events += "schedule:${operationId.value}"
            scheduleCalls += 1
            scheduledOperations += operationId
            return if (scheduleResults.isEmpty()) {
                VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
            } else {
                scheduleResults.removeFirst()
            }
        }

        override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
            events += "schedule-resume:${operationId.value}"
            resumeScheduleCalls += 1
            resumeScheduledOperations += operationId
            return if (resumeResults.isEmpty()) {
                VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
            } else {
                resumeResults.removeFirst()
            }
        }

        override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
            events += "pause:${operationId.value}"
            if (!pauseProducesDurablePaused) return VideoDownloadExecutionResult.TerminalFailure("pause rejected")
            val current = (snapshot(operationId) as VideoDownloadOperationSnapshot.Active).attempt
            replaceCurrent(current.copy(phase = VideoDownloadAttemptPhase.Paused, updatedAtEpochMillis = nowEpochMillis))
            return VideoDownloadExecutionResult.RequiresExplicitResume
        }

        override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
            events += "cancel-scheduled:${operationId.value}"
        }

        override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult {
            events += "cancel:${operationId.value}"
            cancelCalls += 1
            persistentState = persistentState.copy(
                activeAttemptsById = persistentState.activeAttemptsById.filterValues { it.operationId != operationId },
            )
            return VideoDownloadExecutionResult.Cancelled
        }

        fun replaceCurrent(attempt: VideoDownloadAttempt) {
            persistentState = persistentState.copy(
                activeAttemptsById = persistentState.activeAttemptsById.filterValues { it.operationId != attempt.operationId } +
                    (attempt.managedVideoDownloadId to attempt),
            )
        }

        fun addCompleted(completed: CompletedVideoDownload) {
            persistentState = persistentState.copy(
                completedById = persistentState.completedById + (completed.managedVideoDownloadId to completed),
            )
        }

        fun removeCurrentExternally() {
            persistentState = persistentState.copy(activeAttemptsById = emptyMap())
        }

        fun completeCurrent() {
            val current = persistentState.activeAttemptsById.values.single { it.operationId == OPERATION }
            val total = current.identity.expectedTotalBytes ?: 100L
            val completed = CompletedVideoDownload(
                operationId = current.operationId,
                managedVideoDownloadId = current.managedVideoDownloadId,
                identity = current.identity,
                presentation = current.presentation,
                asset = VideoPublishedAsset("external_primary", 1L, "content://video/1", total),
                completedAtEpochMillis = 100L,
            )
            persistentState = VideoDownloadPersistentState(completedById = mapOf(completed.managedVideoDownloadId to completed))
        }
    }

    private companion object {
        val VIDEO_REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "17737761")
        val OTHER_VIDEO_REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "other-video")
        val SONG = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "951234")
        val VIDEO = Video(VIDEO_REF, "Target MV", 120_000L)
        val OPERATION = VideoDownloadOperationId("vdo_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        val OPERATION_2 = VideoDownloadOperationId("vdo_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
        val OPERATION_3 = VideoDownloadOperationId("vdo_cccccccccccccccccccccccccccccccc")
    }
}
