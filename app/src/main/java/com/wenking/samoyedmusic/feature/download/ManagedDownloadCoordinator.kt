package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadRepository
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.StandardAudioFormat
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.sniffStandardAudioFormat
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ManagedDownloadAdmission {
    data class Admitted(val attempt: ManagedDownloadAttempt) : ManagedDownloadAdmission
    data class Existing(val managedDownloadId: String) : ManagedDownloadAdmission
    data class SongAlreadyManaged(val songRef: RemoteCatalogRef?) : ManagedDownloadAdmission
}

sealed interface ManagedDownloadOperationResult {
    data class Completed(val completedDownload: CompletedDownload) : ManagedDownloadOperationResult
    data class Existing(val completedDownload: CompletedDownload) : ManagedDownloadOperationResult
    data class Rejected(val detail: String) : ManagedDownloadOperationResult
    data class Failed(val detail: String? = null) : ManagedDownloadOperationResult
    data object Deferred : ManagedDownloadOperationResult
}

sealed interface ManagedDownloadDeleteResult {
    data object Deleted : ManagedDownloadDeleteResult
    data class Failed(val detail: String? = null) : ManagedDownloadDeleteResult
    data class PartialStorageFailure(val detail: String? = null) : ManagedDownloadDeleteResult
    data object NotFound : ManagedDownloadDeleteResult
}

class ManagedDownloadCoordinator(
    private val repository: ManagedDownloadRepository,
    private val mediaStore: ManagedDownloadMediaStoreGateway,
) {
    private val lanes = ConcurrentHashMap<String, Mutex>()
    private val orphanSafetyLock = Any()
    private val liveUnjournaledTickets = linkedSetOf<MediaStoreAssetKey>()

    fun loadState(): ManagedDownloadPersistentState = repository.loadState()

    suspend fun admitTransfer(
        request: DownloadRequestIdentity,
        presentation: ManagedDownloadPresentationMetadata,
        privatePartial: File,
        now: Long,
        accountNamespace: String? = null,
    ): ManagedDownloadAdmission = lane(request.ownershipKey).withLock {
        val managedId = managedDownloadIdFor(request)
        repository.getAttempt(managedId)?.let { return@withLock ManagedDownloadAdmission.Existing(managedId) }
        repository.getCompleted(managedId)?.let { existing ->
            if (existing.availability != ManagedDownloadAvailability.Missing) {
                return@withLock ManagedDownloadAdmission.Existing(managedId)
            }
        }
        repository.listCompleted()
            .filter {
                it.requestIdentity.ownershipKey == request.ownershipKey &&
                    it.availability == ManagedDownloadAvailability.Missing
            }
            .forEach { repository.removeCompleted(it.managedDownloadId) }
        if (!retireSupersededCloudAttemptsLocked(request)) {
            val stale = repository.listAttempts().firstOrNull {
                it.requestIdentity.ownershipKey == request.ownershipKey
            }
            return@withLock ManagedDownloadAdmission.Existing(stale?.managedDownloadId ?: managedId)
        }
        if (repository.hasBlockingIdentity(request)) {
            return@withLock ManagedDownloadAdmission.SongAlreadyManaged(request.songRef)
        }
        val attempt = ManagedDownloadAttempt(
            managedDownloadId = managedId,
            requestIdentity = request,
            presentation = presentation,
            partialPath = privatePartial.absoluteFile.normalize().path,
            phase = ManagedDownloadAttemptPhase.TransferInProgress,
            updatedAtEpochMillis = now,
            accountNamespace = accountNamespace,
        )
        repository.putAttempt(attempt)
        ManagedDownloadAdmission.Admitted(attempt)
    }

    private fun retireSupersededCloudAttemptsLocked(request: DownloadRequestIdentity): Boolean {
        if (request.nativeCloud == null) return true
        val superseded = repository.listAttempts().filter { attempt ->
            attempt.requestIdentity.nativeCloud != null &&
                attempt.requestIdentity.ownershipKey == request.ownershipKey &&
                attempt.managedDownloadId != request.stableId
        }
        for (attempt in superseded) {
            attempt.mediaStoreAssetKey?.let { ticket ->
                val deletion = mediaStore.delete(ticket)
                if (deletion is MediaStoreDeleteResult.Failure &&
                    mediaStore.inspect(ticket) !is MediaStoreAssetInspection.Missing
                ) return false
            }
            val partial = File(attempt.partialPath)
            if (partial.exists() && !partial.delete()) return false
            if (!repository.removeAttempt(attempt.managedDownloadId)) return false
        }
        return true
    }

    suspend fun publishTransferredBytes(
        managedDownloadId: String,
        transferResult: DownloadTransferResult,
        privatePartial: File,
        now: Long,
        sessionCurrent: (() -> Boolean)? = null,
        sessionLease: DownloadSessionSideEffectLease? = null,
    ): ManagedDownloadOperationResult {
        val authority = repository.getAttempt(managedDownloadId)
        if (authority == null) {
            return repository.getCompleted(managedDownloadId)
                ?.let(ManagedDownloadOperationResult::Existing)
                ?: ManagedDownloadOperationResult.Rejected("Unknown managed download attempt.")
        }
        return lane(authority.requestIdentity.ownershipKey).withLock {
            val current = repository.getAttempt(managedDownloadId)
                ?: return@withLock repository.getCompleted(managedDownloadId)
                    ?.let(ManagedDownloadOperationResult::Existing)
                    ?: ManagedDownloadOperationResult.Rejected("Managed download attempt is no longer active.")
            if (sessionLease?.isCurrent() == false || sessionCurrent?.invoke() == false) {
                repository.putAttempt(current.copy(phase = ManagedDownloadAttemptPhase.Paused,
                    updatedAtEpochMillis = now, failureDetail = null))
                return@withLock ManagedDownloadOperationResult.Deferred
            }
            val normalizedTransferResult = normalizeUnknownCompletedContainer(transferResult, privatePartial)
            when (val validation = DownloadCompletionValidator.validate(normalizedTransferResult, privatePartial)) {
                is DownloadCompletionValidation.Rejected -> {
                    val rejectedState = normalizedTransferResult.state
                    val checkpoint = rejectedState.partial?.takeIf { it.requestIdentity == current.requestIdentity }
                        ?: current.partialDescriptor
                    repository.putAttempt(
                        current.withTransferState(
                            phase = ManagedDownloadAttemptPhase.FailedTransfer,
                            state = rejectedState,
                            privatePartial = privatePartial,
                            checkpoint = checkpoint,
                            now = now,
                            failureDetail = validation.reason.name,
                        ),
                    )
                    ManagedDownloadOperationResult.Rejected(validation.reason.name)
                }
                is DownloadCompletionValidation.Valid -> {
                    val ready = current.withValidatedArtifact(validation.artifact, privatePartial, now)
                    repository.putAttempt(ready)
                    publishValidatedLocked(ready, validation.artifact, privatePartial, now, sessionCurrent, sessionLease)
                }
            }
        }
    }

    private fun normalizeUnknownCompletedContainer(
        transferResult: DownloadTransferResult,
        privatePartial: File,
    ): DownloadTransferResult {
        val bytesComplete = transferResult as? DownloadTransferResult.BytesComplete ?: return transferResult
        val partial = bytesComplete.state.partial ?: return transferResult
        if (partial.containerFamily != DownloadContainerFamily.Unknown) return transferResult
        if (!privatePartial.exists() || !privatePartial.isFile) return transferResult
        val prefix = try {
            privatePartial.inputStream().use { input ->
                val buffer = ByteArray(64)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                buffer.copyOf(total)
            }
        } catch (_: Exception) {
            return transferResult
        }
        val (sniffedFamily, sniffedExtension) = when (sniffStandardAudioFormat(prefix)) {
            StandardAudioFormat.Mp3 -> DownloadContainerFamily.Mp3 to "mp3"
            StandardAudioFormat.Flac -> DownloadContainerFamily.Flac to "flac"
            StandardAudioFormat.M4a -> DownloadContainerFamily.ProviderOriginal to "m4a"
            StandardAudioFormat.Aac -> DownloadContainerFamily.ProviderOriginal to "aac"
            StandardAudioFormat.Vorbis -> DownloadContainerFamily.ProviderOriginal to "ogg"
            StandardAudioFormat.Opus -> DownloadContainerFamily.ProviderOriginal to "opus"
            StandardAudioFormat.Wav -> DownloadContainerFamily.ProviderOriginal to "wav"
            null -> return transferResult
        }
        return bytesComplete.copy(
            state = bytesComplete.state.copy(
                partial = partial.copy(
                    containerFamily = sniffedFamily,
                    extension = sniffedExtension,
                ),
            ),
        )
    }

    suspend fun settleTransferAttempt(
        managedDownloadId: String,
        attemptResult: DownloadTransferAttemptResult,
        privatePartial: File,
        now: Long,
    ): ManagedDownloadOperationResult = when (attemptResult) {
        is DownloadTransferAttemptResult.SourceFailure -> settleTransferFailure(
            managedDownloadId = managedDownloadId,
            state = null,
            privatePartial = privatePartial,
            now = now,
            detail = "SourceFailure:${attemptResult.failure.durableCategory()}",
        )

        is DownloadTransferAttemptResult.Transfer -> if (
            attemptResult.sessionLease?.isCurrent() == false ||
            attemptResult.sessionCurrent?.invoke() == false
        ) {
            settlePaused(
                managedDownloadId, attemptResult.result.state.copy(phase = DownloadTransferPhase.Paused),
                privatePartial, now,
            )
        } else when (val result = attemptResult.result) {
            is DownloadTransferResult.BytesComplete,
            is DownloadTransferResult.AwaitingValidation,
            -> publishTransferredBytes(
                managedDownloadId = managedDownloadId,
                transferResult = result,
                privatePartial = privatePartial,
                now = now,
                sessionCurrent = attemptResult.sessionCurrent,
                sessionLease = attemptResult.sessionLease,
            )

            is DownloadTransferResult.Paused -> settlePaused(
                managedDownloadId = managedDownloadId,
                state = result.state,
                privatePartial = privatePartial,
                now = now,
            )

            is DownloadTransferResult.Cancelled -> settleCancelled(managedDownloadId, privatePartial)

            is DownloadTransferResult.Failed -> settleTransferFailure(
                managedDownloadId = managedDownloadId,
                state = result.state,
                privatePartial = privatePartial,
                now = now,
                detail = "TransferFailure:${result.failure.durableCategory()}",
            )
        }

        DownloadTransferAttemptResult.Superseded -> ManagedDownloadOperationResult.Deferred
        DownloadTransferAttemptResult.ReentrantAttemptRejected ->
            ManagedDownloadOperationResult.Rejected("A transfer is already active for this partial file.")
    }

    suspend fun prepareExplicitTransfer(
        managedDownloadId: String,
        now: Long,
    ): ManagedDownloadAttempt? {
        val authority = repository.getAttempt(managedDownloadId) ?: return null
        return lane(authority.requestIdentity.ownershipKey).withLock {
            val current = repository.getAttempt(managedDownloadId) ?: return@withLock null
            if (current.phase !in setOf(
                    ManagedDownloadAttemptPhase.Paused,
                    ManagedDownloadAttemptPhase.FailedTransfer,
                    ManagedDownloadAttemptPhase.TransferInProgress,
                )
            ) {
                return@withLock null
            }
            current.copy(
                phase = ManagedDownloadAttemptPhase.TransferInProgress,
                updatedAtEpochMillis = now,
                failureDetail = null,
            ).also(repository::putAttempt)
        }
    }

    suspend fun prepareExplicitTransferIfCurrent(
        expected: ManagedDownloadAttempt,
        now: Long,
        isAuthorized: () -> Boolean,
    ): ManagedDownloadAttempt? = lane(expected.requestIdentity.ownershipKey).withLock {
        val current = repository.getAttempt(expected.managedDownloadId) ?: return@withLock null
        if (current != expected || !isAuthorized() ||
            current.phase !in setOf(
                ManagedDownloadAttemptPhase.Paused,
                ManagedDownloadAttemptPhase.FailedTransfer,
                ManagedDownloadAttemptPhase.TransferInProgress,
            )
        ) return@withLock null
        current.copy(
            phase = ManagedDownloadAttemptPhase.TransferInProgress,
            updatedAtEpochMillis = now,
            failureDetail = null,
        ).also(repository::putAttempt)
    }

    internal suspend fun rejectExplicitResume(
        attempt: ManagedDownloadAttempt,
        reason: DownloadResumeRejection,
        now: Long,
    ): ManagedDownloadOperationResult = settleTransferFailure(
        attempt.managedDownloadId, null, File(attempt.partialPath), now,
        "ResumeAuthorization:${reason.name}",
    )

    fun checkpointTransferProgress(
        managedDownloadId: String,
        state: DownloadTransferState,
        privatePartial: File,
        now: Long,
    ): Boolean {
        val current = repository.getAttempt(managedDownloadId) ?: return false
        if (current.phase != ManagedDownloadAttemptPhase.TransferInProgress ||
            state.requestIdentity != current.requestIdentity
        ) {
            return false
        }
        repository.putAttempt(
            current.withTransferState(
                phase = ManagedDownloadAttemptPhase.TransferInProgress,
                state = state,
                privatePartial = privatePartial,
                checkpoint = state.partial ?: current.partialDescriptor,
                now = now,
                failureDetail = null,
            ),
        )
        return true
    }

    private suspend fun settlePaused(
        managedDownloadId: String,
        state: DownloadTransferState,
        privatePartial: File,
        now: Long,
    ): ManagedDownloadOperationResult {
        val authority = repository.getAttempt(managedDownloadId)
            ?: return ManagedDownloadOperationResult.Rejected("Unknown managed download attempt.")
        return lane(authority.requestIdentity.ownershipKey).withLock {
            val current = repository.getAttempt(managedDownloadId)
                ?: return@withLock ManagedDownloadOperationResult.Rejected("Managed download attempt is no longer active.")
            if (state.requestIdentity != current.requestIdentity) {
                return@withLock persistFailedTransfer(
                    current,
                    state,
                    privatePartial,
                    now,
                    "TransferFailure:IdentityMismatch",
                )
            }
            val checkpoint = state.partial ?: current.partialDescriptor
            if (state.bytesTransferred > 0L && checkpoint == null) {
                return@withLock persistFailedTransfer(
                    current,
                    state,
                    privatePartial,
                    now,
                    "TransferFailure:MissingPauseCheckpoint",
                )
            }
            repository.putAttempt(
                current.withTransferState(
                    phase = ManagedDownloadAttemptPhase.Paused,
                    state = state,
                    privatePartial = privatePartial,
                    checkpoint = checkpoint,
                    now = now,
                    failureDetail = null,
                ),
            )
            ManagedDownloadOperationResult.Deferred
        }
    }

    private suspend fun settleCancelled(
        managedDownloadId: String,
        privatePartial: File,
    ): ManagedDownloadOperationResult {
        val authority = repository.getAttempt(managedDownloadId)
            ?: return ManagedDownloadOperationResult.Rejected("Unknown managed download attempt.")
        return lane(authority.requestIdentity.ownershipKey).withLock {
            val current = repository.getAttempt(managedDownloadId)
                ?: return@withLock ManagedDownloadOperationResult.Rejected("Managed download attempt is no longer active.")

            current.mediaStoreAssetKey?.let { ticket ->
                val deletion = mediaStore.delete(ticket)
                if (deletion is MediaStoreDeleteResult.Failure &&
                    mediaStore.inspect(ticket) !is MediaStoreAssetInspection.Missing
                ) {
                    return@withLock ManagedDownloadOperationResult.Failed(
                        deletion.detail ?: "Cancelled publication asset could not be removed.",
                    )
                }
            }

            val removed = runCatching {
                if (privatePartial.exists() && !privatePartial.delete()) {
                    error("Cancelled transfer partial could not be removed.")
                }
                repository.removeAttempt(managedDownloadId)
            }
            if (removed.isSuccess) {
                ManagedDownloadOperationResult.Rejected("Cancelled")
            } else {
                ManagedDownloadOperationResult.Failed(removed.exceptionOrNull()?.message)
            }
        }
    }

    /** Explicit user cancellation for an attempt that has no active byte-transfer callback. */
    suspend fun cancelTransferAttempt(
        managedDownloadId: String,
        privatePartial: File,
    ): ManagedDownloadOperationResult = settleCancelled(managedDownloadId, privatePartial)

    private suspend fun settleTransferFailure(
        managedDownloadId: String,
        state: DownloadTransferState?,
        privatePartial: File,
        now: Long,
        detail: String,
    ): ManagedDownloadOperationResult {
        val authority = repository.getAttempt(managedDownloadId)
            ?: return ManagedDownloadOperationResult.Rejected("Unknown managed download attempt.")
        return lane(authority.requestIdentity.ownershipKey).withLock {
            val current = repository.getAttempt(managedDownloadId)
                ?: return@withLock ManagedDownloadOperationResult.Rejected("Managed download attempt is no longer active.")
            persistFailedTransfer(current, state, privatePartial, now, detail)
        }
    }

    private fun persistFailedTransfer(
        current: ManagedDownloadAttempt,
        state: DownloadTransferState?,
        privatePartial: File,
        now: Long,
        detail: String,
    ): ManagedDownloadOperationResult.Failed {
        repository.putAttempt(
            current.withTransferState(
                phase = ManagedDownloadAttemptPhase.FailedTransfer,
                state = state,
                privatePartial = privatePartial,
                checkpoint = state?.partial ?: current.partialDescriptor,
                now = now,
                failureDetail = detail,
            ),
        )
        return ManagedDownloadOperationResult.Failed(detail)
    }

    private fun ManagedDownloadAttempt.withTransferState(
        phase: ManagedDownloadAttemptPhase,
        state: DownloadTransferState?,
        privatePartial: File,
        checkpoint: DownloadPartialDescriptor?,
        now: Long,
        failureDetail: String?,
    ): ManagedDownloadAttempt = copy(
        partialPath = privatePartial.absoluteFile.normalize().path,
        phase = phase,
        resolvedQuality = checkpoint?.resolvedQuality ?: resolvedQuality,
        providerRenditionHash = checkpoint?.providerRenditionHash ?: providerRenditionHash,
        containerFamily = checkpoint?.containerFamily ?: containerFamily,
        extension = checkpoint?.extension ?: extension,
        expectedFileSize = if (checkpoint != null) checkpoint.expectedFileSize else state?.expectedBytes ?: expectedFileSize,
        partialDescriptor = checkpoint,
        mediaStoreAssetKey = null,
        updatedAtEpochMillis = now,
        failureDetail = failureDetail,
    )

    /**
     * Reconciles durable publication windows. TransferInProgress/FailedTransfer are intentionally
     * left restartable for the later root/background owner to re-enter D1-A source resolution.
     */
    suspend fun recoverAll(
        now: Long,
        reauthorizeCloud: suspend (ManagedDownloadAttempt) -> DownloadSourceDescriptor? = { null },
    ) {
        val snapshot = repository.loadState()
        synchronized(orphanSafetyLock) {
            val latestState = runCatching { repository.loadState() }.getOrNull()
            if (latestState != null) {
                val persistedTickets = latestState.activeAttemptsById.values
                    .mapNotNullTo(linkedSetOf()) { it.mediaStoreAssetKey }
                runCatching { mediaStore.cleanupOwnedPendingOrphans(persistedTickets + liveUnjournaledTickets) }
            }
        }

        for (observed in snapshot.activeAttemptsById.values) {
            val publicationPhase = observed.phase in setOf(
                ManagedDownloadAttemptPhase.TransferBytesComplete,
                ManagedDownloadAttemptPhase.Publishing,
                ManagedDownloadAttemptPhase.FailedPublish,
                ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            )
            val cloudAuthorization = if (observed.requestIdentity.nativeCloud != null && publicationPhase) {
                reauthorizeCloud(observed)
            } else {
                null
            }
            lane(observed.requestIdentity.ownershipKey).withLock {
                val attempt = repository.getAttempt(observed.managedDownloadId) ?: return@withLock
                if (attempt.requestIdentity.nativeCloud != null && publicationPhase) {
                    // Reauthorization happens outside the ownership lane. A cancel/re-admit can
                    // legally replace the durable record with the same stable id in that window;
                    // a recovery snapshot must never operate on that later attempt.
                    if (attempt != observed) return@withLock
                    if (!attempt.acceptsFreshCloudPublicationAuthorization(cloudAuthorization)) {
                        pausePrivatePublicationLocked(attempt, now)
                        return@withLock
                    }
                    when (attempt.phase) {
                        ManagedDownloadAttemptPhase.TransferBytesComplete ->
                            recoverValidatedAttempt(
                                attempt,
                                now,
                                cloudAuthorization!!.transferSessionCurrent,
                                cloudAuthorization.transferSessionLease,
                            )
                        ManagedDownloadAttemptPhase.Publishing,
                        ManagedDownloadAttemptPhase.FailedPublish,
                        -> recoverPublication(
                            attempt,
                            now,
                            cloudAuthorization!!.transferSessionCurrent,
                            cloudAuthorization.transferSessionLease,
                        )
                        ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit ->
                            recoverFinalized(
                                attempt,
                                now,
                                cloudAuthorization!!.transferSessionCurrent,
                                cloudAuthorization.transferSessionLease,
                            )
                        else -> Unit
                    }
                    return@withLock
                }
                // No persisted Lite generation can independently authorize publication on restart.
                if (attempt.requestIdentity.backendProvenance ==
                    KugouBackendProvenance.Known(KugouBackend.LITE) &&
                    attempt.phase in setOf(
                        ManagedDownloadAttemptPhase.TransferBytesComplete,
                        ManagedDownloadAttemptPhase.Publishing,
                        ManagedDownloadAttemptPhase.FailedPublish,
                        ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
                    )
                ) {
                    val removed = attempt.mediaStoreAssetKey?.let { ticket ->
                        mediaStore.delete(ticket) !is MediaStoreDeleteResult.Failure
                    } ?: true
                    if (removed) {
                        repository.putAttempt(attempt.copy(
                            phase = ManagedDownloadAttemptPhase.Paused,
                            mediaStoreAssetKey = null,
                            updatedAtEpochMillis = now,
                        ))
                    }
                    return@withLock
                }
                when (attempt.phase) {
                    ManagedDownloadAttemptPhase.TransferInProgress,
                    ManagedDownloadAttemptPhase.Paused,
                    ManagedDownloadAttemptPhase.FailedTransfer,
                    -> Unit

                    ManagedDownloadAttemptPhase.TransferBytesComplete -> recoverValidatedAttempt(attempt, now)
                    ManagedDownloadAttemptPhase.Publishing,
                    ManagedDownloadAttemptPhase.FailedPublish,
                    -> recoverPublication(attempt, now)

                    ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit -> recoverFinalized(attempt, now)
                }
            }
        }
        reconcileCompleted()
    }

    private fun ManagedDownloadAttempt.acceptsFreshCloudPublicationAuthorization(
        fresh: DownloadSourceDescriptor?,
    ): Boolean {
        if (requestIdentity.nativeCloud == null || fresh == null) return false
        val checkpoint = partialDescriptor ?: return false
        return fresh.requestIdentity == requestIdentity &&
            fresh.authorityScope == DownloadSourceAuthorityScope.CurrentAccountSession &&
            fresh.transferSessionCurrent != null &&
            fresh.transferSessionLease != null &&
            fresh.transferSessionLease.isCurrent() &&
            fresh.transferSessionCurrent.invoke() &&
            checkpoint.isCompatibleWith(fresh) &&
            checkpoint.bytesStored == checkpoint.expectedFileSize
    }

    private fun pausePrivatePublicationLocked(attempt: ManagedDownloadAttempt, now: Long) {
        val removed = attempt.mediaStoreAssetKey?.let { ticket ->
            mediaStore.delete(ticket) !is MediaStoreDeleteResult.Failure ||
                mediaStore.inspect(ticket) is MediaStoreAssetInspection.Missing
        } ?: true
        if (removed) {
            repository.putAttempt(
                attempt.copy(
                    phase = ManagedDownloadAttemptPhase.Paused,
                    mediaStoreAssetKey = null,
                    updatedAtEpochMillis = now,
                    failureDetail = null,
                ),
            )
        }
    }

    /** Explicit Retry for one previously selected failed publication, not global startup recovery. */
    suspend fun recoverFailedPublicationIfCurrent(
        expected: ManagedDownloadAttempt,
        now: Long,
        freshAuthorization: DownloadSourceDescriptor? = null,
        isAuthorized: () -> Boolean,
    ): Boolean = lane(expected.requestIdentity.ownershipKey).withLock {
        val current = repository.getAttempt(expected.managedDownloadId) ?: return@withLock false
        if (current != expected || current.phase != ManagedDownloadAttemptPhase.FailedPublish ||
            !isAuthorized()
        ) return@withLock false
        val requiresFreshAuthorization = current.requestIdentity.nativeCloud != null ||
            current.requestIdentity.backendProvenance == KugouBackendProvenance.Known(KugouBackend.LITE)
        val fresh = if (requiresFreshAuthorization) freshAuthorization ?: return@withLock false else null
        val checkpoint = if (requiresFreshAuthorization) current.partialDescriptor ?: return@withLock false else null
        if (requiresFreshAuthorization && (
                fresh!!.authorityScope != DownloadSourceAuthorityScope.CurrentAccountSession ||
                    fresh.transferSessionCurrent == null ||
                    fresh.transferSessionLease == null ||
                    !fresh.transferSessionLease.isCurrent() ||
                    fresh.transferSessionCurrent.invoke() == false ||
                    !checkpoint!!.isCompatibleWith(fresh) ||
                    checkpoint.bytesStored != checkpoint.expectedFileSize
                )
        ) return@withLock false
        recoverPublication(
            current,
            now,
            fresh?.transferSessionCurrent,
            fresh?.transferSessionLease,
        )
        true
    }

    suspend fun reconcileCompleted() {
        repository.listCompleted().forEach { observed ->
            lane(observed.requestIdentity.ownershipKey).withLock {
                val completed = repository.getCompleted(observed.managedDownloadId) ?: return@withLock
                val nextAvailability = when (val inspection = mediaStore.inspect(completed.mediaStoreAssetKey)) {
                    MediaStoreAssetInspection.Missing -> ManagedDownloadAvailability.Missing
                    is MediaStoreAssetInspection.Unverified -> ManagedDownloadAvailability.Unverified
                    is MediaStoreAssetInspection.Present -> if (!inspection.isPending && inspection.sizeBytes == completed.byteSize) {
                        ManagedDownloadAvailability.Available
                    } else {
                        ManagedDownloadAvailability.Unverified
                    }
                }
                if (nextAvailability != completed.availability) {
                    repository.replaceCompleted(completed.copy(availability = nextAvailability))
                }
            }
        }
    }

    suspend fun deleteDownload(managedDownloadId: String): ManagedDownloadDeleteResult =
        deleteDownloadInternal(managedDownloadId, expected = null)

    suspend fun deleteDownloadIfCurrent(expected: CompletedDownload): ManagedDownloadDeleteResult =
        deleteDownloadInternal(expected.managedDownloadId, expected)

    suspend fun deleteDownloadIfCurrent(
        expected: CompletedDownload,
        isAuthorized: () -> Boolean,
    ): ManagedDownloadDeleteResult = deleteDownloadInternal(expected.managedDownloadId, expected, isAuthorized)

    private suspend fun deleteDownloadInternal(
        managedDownloadId: String,
        expected: CompletedDownload?,
        isAuthorized: (() -> Boolean)? = null,
    ): ManagedDownloadDeleteResult {
        val ownershipKey = repository.getCompleted(managedDownloadId)?.requestIdentity?.ownershipKey
            ?: repository.getAttempt(managedDownloadId)?.requestIdentity?.ownershipKey
            ?: return ManagedDownloadDeleteResult.NotFound
        return lane(ownershipKey).withLock {
            val completed = repository.getCompleted(managedDownloadId) ?: return@withLock ManagedDownloadDeleteResult.NotFound
            if (expected != null && completed != expected) return@withLock ManagedDownloadDeleteResult.NotFound
            // The ownership mutex may suspend: consult live playback again immediately before deleting.
            if (isAuthorized?.invoke() == false) return@withLock ManagedDownloadDeleteResult.NotFound
            when (val deletion = mediaStore.delete(completed.mediaStoreAssetKey)) {
                MediaStoreDeleteResult.Deleted,
                MediaStoreDeleteResult.Missing,
                -> try {
                    val removed = if (expected != null) repository.removeCompletedIfCurrent(expected)
                        else repository.removeCompleted(managedDownloadId)
                    if (removed) ManagedDownloadDeleteResult.Deleted else ManagedDownloadDeleteResult.NotFound
                } catch (error: Exception) {
                    ManagedDownloadDeleteResult.PartialStorageFailure(error.message)
                }
                is MediaStoreDeleteResult.Failure -> {
                    if (mediaStore.inspect(completed.mediaStoreAssetKey) is MediaStoreAssetInspection.Missing) {
                        try {
                            val removed = if (expected != null) repository.removeCompletedIfCurrent(expected)
                                else repository.removeCompleted(managedDownloadId)
                            if (removed) ManagedDownloadDeleteResult.Deleted else ManagedDownloadDeleteResult.NotFound
                        } catch (error: Exception) {
                            ManagedDownloadDeleteResult.PartialStorageFailure(error.message)
                        }
                    } else {
                        ManagedDownloadDeleteResult.Failed(deletion.detail)
                    }
                }
            }
        }
    }

    private fun lane(ownershipKey: String): Mutex =
        lanes.computeIfAbsent(ownershipKey) { Mutex() }

    private fun ManagedDownloadAttempt.withValidatedArtifact(
        artifact: ValidatedDownloadArtifact,
        privatePartial: File,
        now: Long,
    ): ManagedDownloadAttempt = copy(
        partialPath = privatePartial.absoluteFile.normalize().path,
        phase = ManagedDownloadAttemptPhase.TransferBytesComplete,
        resolvedQuality = artifact.resolvedQuality,
        providerRenditionHash = artifact.providerRenditionHash,
        containerFamily = artifact.containerFamily,
        extension = artifact.extension,
        expectedFileSize = artifact.expectedFileSize,
        partialDescriptor = artifact.partialDescriptor,
        mediaStoreAssetKey = null,
        updatedAtEpochMillis = now,
        failureDetail = null,
    )

    private fun publishValidatedLocked(
        attempt: ManagedDownloadAttempt,
        artifact: ValidatedDownloadArtifact,
        privatePartial: File,
        now: Long,
        sessionCurrent: (() -> Boolean)? = null,
        sessionLease: DownloadSessionSideEffectLease? = null,
    ): ManagedDownloadOperationResult {
        fun isSessionCurrent(): Boolean =
            sessionLease?.isCurrent() ?: (sessionCurrent?.invoke() != false)

        if (!isSessionCurrent()) {
            repository.putAttempt(attempt.copy(phase = ManagedDownloadAttemptPhase.Paused,
                mediaStoreAssetKey = null, updatedAtEpochMillis = now))
            return ManagedDownloadOperationResult.Deferred
        }
        var publishing = attempt.copy(
            phase = ManagedDownloadAttemptPhase.Publishing,
            mediaStoreAssetKey = null,
            updatedAtEpochMillis = now,
            failureDetail = null,
        )
        repository.putAttempt(publishing)
        val publicationRequest = ManagedDownloadPublicationRequest(
            managedDownloadId = attempt.managedDownloadId,
            artifact = artifact,
            presentation = attempt.presentation,
        )
        val ticket = try {
            synchronized(orphanSafetyLock) {
                mediaStore.insertPending(publicationRequest).also { inserted ->
                    liveUnjournaledTickets += inserted.assetKey
                }
            }
        } catch (error: Exception) {
            repository.putAttempt(
                publishing.copy(
                    phase = ManagedDownloadAttemptPhase.FailedPublish,
                    failureDetail = error.message,
                    updatedAtEpochMillis = now,
                ),
            )
            return ManagedDownloadOperationResult.Failed(error.message)
        }
        publishing = publishing.copy(mediaStoreAssetKey = ticket.assetKey, updatedAtEpochMillis = now)
        try {
            repository.putAttempt(publishing)
        } finally {
            synchronized(orphanSafetyLock) {
                liveUnjournaledTickets -= ticket.assetKey
            }
        }
        if (!isSessionCurrent()) {
            return settlePublishFailure(publishing, ticket.assetKey, "Lite session revoked after pending insert.", now)
        }

        val copied = try {
            mediaStore.copyFromPrivateFile(ticket, privatePartial)
        } catch (error: Exception) {
            return settlePublishFailure(publishing, ticket.assetKey, error.message, now)
        }
        if (copied != artifact.byteSize) {
            return settlePublishFailure(
                publishing,
                ticket.assetKey,
                "Published byte count $copied did not match ${artifact.byteSize}.",
                now,
            )
        }
        if (!isSessionCurrent()) {
            return settlePublishFailure(publishing, ticket.assetKey, "Lite session revoked during publication.", now)
        }

        val finalized = try {
            if (sessionLease == null) {
                mediaStore.finalize(ticket)
            } else {
                when (val guarded = sessionLease.runIfCurrent { mediaStore.finalize(ticket) }) {
                    is DownloadSessionSideEffectResult.Current -> guarded.value
                    DownloadSessionSideEffectResult.Stale ->
                        return settlePublishFailure(
                            publishing, ticket.assetKey, "Lite session revoked before finalization.", now,
                        )
                }
            }
        } catch (error: Exception) {
            return settlePublishFailure(publishing, ticket.assetKey, error.message, now)
        }
        if (finalized != 1) {
            return settlePublishFailure(
                publishing,
                ticket.assetKey,
                "MediaStore finalization affected $finalized rows.",
                now,
            )
        }
        if (sessionLease == null && sessionCurrent?.invoke() == false) {
            return settlePublishFailure(publishing, ticket.assetKey, "Lite session revoked before completion.", now)
        }

        val finalizedAttempt = publishing.copy(
            phase = ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            updatedAtEpochMillis = now,
        )
        repository.putAttempt(finalizedAttempt)

        fun inspectAndCommit(): ManagedDownloadOperationResult =
            when (val inspection = mediaStore.inspect(ticket.assetKey)) {
                is MediaStoreAssetInspection.Present -> if (!inspection.isPending &&
                    inspection.sizeBytes == artifact.byteSize
                ) {
                    if (sessionLease == null && sessionCurrent?.invoke() == false) {
                        settlePublishFailure(
                            finalizedAttempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                            ticket.assetKey,
                            "Lite session revoked during final inspection.",
                            now,
                        )
                    } else {
                        commitCompleted(finalizedAttempt, artifact, privatePartial, now)
                    }
                } else {
                    settlePublishFailure(
                        finalizedAttempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                        ticket.assetKey,
                        "Finalized MediaStore row did not match validated bytes.",
                        now,
                    )
                }
                MediaStoreAssetInspection.Missing -> settlePublishFailure(
                    finalizedAttempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                    ticket.assetKey,
                    "Finalized MediaStore row is missing.",
                    now,
                )
                is MediaStoreAssetInspection.Unverified -> ManagedDownloadOperationResult.Deferred
            }

        return if (sessionLease == null) {
            inspectAndCommit()
        } else {
            when (val guarded = sessionLease.runIfCurrent(::inspectAndCommit)) {
                is DownloadSessionSideEffectResult.Current -> guarded.value
                DownloadSessionSideEffectResult.Stale -> settlePublishFailure(
                    finalizedAttempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                    ticket.assetKey,
                    "Lite session revoked before durable commit.",
                    now,
                )
            }
        }
    }

    private fun settlePublishFailure(
        attempt: ManagedDownloadAttempt,
        assetKey: MediaStoreAssetKey,
        detail: String?,
        now: Long,
    ): ManagedDownloadOperationResult.Failed {
        val deletion = mediaStore.delete(assetKey)
        val retainedTicket = if (deletion is MediaStoreDeleteResult.Failure) assetKey else null
        repository.putAttempt(
            attempt.copy(
                phase = ManagedDownloadAttemptPhase.FailedPublish,
                mediaStoreAssetKey = retainedTicket,
                updatedAtEpochMillis = now,
                failureDetail = detail,
            ),
        )
        return ManagedDownloadOperationResult.Failed(detail)
    }

    private fun recoverValidatedAttempt(
        attempt: ManagedDownloadAttempt,
        now: Long,
        sessionCurrent: (() -> Boolean)? = null,
        sessionLease: DownloadSessionSideEffectLease? = null,
    ) {
        val privatePartial = File(attempt.partialPath)
        val validation = validatePersistedBytes(attempt, privatePartial)
        if (validation is DownloadCompletionValidation.Valid) {
            publishValidatedLocked(attempt, validation.artifact, privatePartial, now, sessionCurrent, sessionLease)
        } else if (validation is DownloadCompletionValidation.Rejected) {
            repository.putAttempt(
                attempt.copy(
                    phase = ManagedDownloadAttemptPhase.FailedTransfer,
                    updatedAtEpochMillis = now,
                    failureDetail = validation.reason.name,
                ),
            )
        }
    }

    private fun recoverPublication(
        attempt: ManagedDownloadAttempt,
        now: Long,
        sessionCurrent: (() -> Boolean)? = null,
        sessionLease: DownloadSessionSideEffectLease? = null,
    ) {
        val assetKey = attempt.mediaStoreAssetKey
        if (assetKey == null) {
            recoverValidatedAttempt(
                attempt.copy(phase = ManagedDownloadAttemptPhase.TransferBytesComplete),
                now,
                sessionCurrent,
                sessionLease,
            )
            return
        }
        when (val inspection = mediaStore.inspect(assetKey)) {
            is MediaStoreAssetInspection.Present -> {
                if (!inspection.isPending && inspection.sizeBytes == attempt.expectedFileSize) {
                    val finalized = attempt.copy(
                        phase = ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
                        updatedAtEpochMillis = now,
                        failureDetail = null,
                    )
                    repository.putAttempt(finalized)
                    recoverFinalized(finalized, now, sessionCurrent, sessionLease)
                } else if (inspection.isPending) {
                    when (mediaStore.delete(assetKey)) {
                        MediaStoreDeleteResult.Deleted,
                        MediaStoreDeleteResult.Missing,
                        -> {
                            val reset = attempt.copy(
                                phase = ManagedDownloadAttemptPhase.TransferBytesComplete,
                                mediaStoreAssetKey = null,
                                updatedAtEpochMillis = now,
                                failureDetail = null,
                            )
                            repository.putAttempt(reset)
                            recoverValidatedAttempt(reset, now, sessionCurrent, sessionLease)
                        }
                        is MediaStoreDeleteResult.Failure -> repository.putAttempt(
                            attempt.copy(phase = ManagedDownloadAttemptPhase.FailedPublish, updatedAtEpochMillis = now),
                        )
                    }
                } else {
                    settlePublishFailure(attempt, assetKey, "Finalized publication size mismatch.", now)
                }
            }
            MediaStoreAssetInspection.Missing -> {
                val reset = attempt.copy(
                    phase = ManagedDownloadAttemptPhase.TransferBytesComplete,
                    mediaStoreAssetKey = null,
                    updatedAtEpochMillis = now,
                    failureDetail = null,
                )
                repository.putAttempt(reset)
                recoverValidatedAttempt(reset, now, sessionCurrent, sessionLease)
            }
            is MediaStoreAssetInspection.Unverified -> Unit
        }
    }

    private fun recoverFinalized(
        attempt: ManagedDownloadAttempt,
        now: Long,
        sessionCurrent: (() -> Boolean)? = null,
        sessionLease: DownloadSessionSideEffectLease? = null,
    ) {
        val assetKey = attempt.mediaStoreAssetKey ?: run {
            repository.putAttempt(
                attempt.copy(
                    phase = ManagedDownloadAttemptPhase.FailedPublish,
                    failureDetail = "Finalized publication is missing its MediaStore ticket.",
                    updatedAtEpochMillis = now,
                ),
            )
            return
        }

        /**
         * Keep the Auth transition lease narrow: inspect and, only for an already-finalized exact
         * artifact, durable commit are one linearized side effect. Recovery work for Pending or
         * Missing rows is deliberately decided here but executed after the lease is released.
         */
        fun inspectAndCommitIfFinal(): Pair<MediaStoreAssetInspection, Boolean> {
            val inspection = mediaStore.inspect(assetKey)
            if (inspection is MediaStoreAssetInspection.Present &&
                !inspection.isPending &&
                inspection.sizeBytes == attempt.expectedFileSize
            ) {
                if (sessionLease == null && sessionCurrent?.invoke() == false) {
                    settlePublishFailure(
                        attempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                        assetKey,
                        "Lite session revoked before recovered completion.",
                        now,
                    )
                    return inspection to true
                }
                val artifact = persistedArtifact(attempt) ?: return inspection to true
                commitCompleted(attempt, artifact, File(attempt.partialPath), now)
                return inspection to true
            }
            return inspection to false
        }

        val (inspection, handledInsideLease) = if (sessionLease == null) {
            inspectAndCommitIfFinal()
        } else {
            when (val guarded = sessionLease.runIfCurrent(::inspectAndCommitIfFinal)) {
                is DownloadSessionSideEffectResult.Current -> guarded.value
                DownloadSessionSideEffectResult.Stale -> {
                    settlePublishFailure(
                        attempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                        assetKey,
                        "Lite session revoked before recovered durable commit.",
                        now,
                    )
                    return
                }
            }
        }
        if (handledInsideLease) return

        when (inspection) {
            is MediaStoreAssetInspection.Present -> {
                if (inspection.isPending) {
                    recoverPublication(
                        attempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                        now,
                        sessionCurrent,
                        sessionLease,
                    )
                } else {
                    settlePublishFailure(
                        attempt.copy(phase = ManagedDownloadAttemptPhase.Publishing),
                        assetKey,
                        "Finalized publication size mismatch.",
                        now,
                    )
                }
            }
            MediaStoreAssetInspection.Missing -> {
                val reset = attempt.copy(
                    phase = ManagedDownloadAttemptPhase.TransferBytesComplete,
                    mediaStoreAssetKey = null,
                    updatedAtEpochMillis = now,
                    failureDetail = null,
                )
                repository.putAttempt(reset)
                recoverValidatedAttempt(reset, now, sessionCurrent, sessionLease)
            }
            is MediaStoreAssetInspection.Unverified -> Unit
        }
    }

    private fun validatePersistedBytes(
        attempt: ManagedDownloadAttempt,
        privatePartial: File,
    ): DownloadCompletionValidation {
        val partial = attempt.partialDescriptor
            ?: return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.MissingCheckpoint)
        val expected = attempt.expectedFileSize
            ?: return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.MissingExpectedSize)
        val reconstructed = DownloadTransferResult.BytesComplete(
            DownloadTransferState(
                requestIdentity = attempt.requestIdentity,
                phase = DownloadTransferPhase.BytesComplete,
                bytesTransferred = partial.bytesStored,
                expectedBytes = expected,
                partial = partial,
            ),
        )
        return DownloadCompletionValidator.validate(reconstructed, privatePartial)
    }

    private fun persistedArtifact(attempt: ManagedDownloadAttempt): ValidatedDownloadArtifact? {
        val partial = attempt.partialDescriptor ?: return null
        val expected = attempt.expectedFileSize ?: return null
        val resolved = attempt.resolvedQuality ?: return null
        val hash = attempt.providerRenditionHash ?: return null
        val container = attempt.containerFamily ?: return null
        val extension = attempt.extension ?: return null
        val mimeType = when (container) {
            DownloadContainerFamily.Mp3 -> "audio/mpeg"
            DownloadContainerFamily.Flac -> "audio/flac"
            DownloadContainerFamily.ProviderOriginal -> when (extension.trim().lowercase()) {
                "m4a" -> "audio/mp4"
                "aac" -> "audio/aac"
                "ogg", "oga", "opus" -> "audio/ogg"
                "wav" -> "audio/wav"
                "wma" -> "audio/x-ms-wma"
                else -> return null
            }
            DownloadContainerFamily.Unknown -> return null
        }
        return ValidatedDownloadArtifact(
            requestIdentity = attempt.requestIdentity,
            requestedQuality = attempt.requestIdentity.requestedQuality,
            resolvedQuality = resolved,
            providerRenditionHash = hash,
            providerHashIsVerifiedChecksum = false,
            containerFamily = container,
            extension = extension,
            mimeType = mimeType,
            expectedFileSize = expected,
            byteSize = expected,
            partialDescriptor = partial,
        )
    }

    private fun commitCompleted(
        attempt: ManagedDownloadAttempt,
        artifact: ValidatedDownloadArtifact,
        privatePartial: File,
        now: Long,
    ): ManagedDownloadOperationResult {
        val assetKey = attempt.mediaStoreAssetKey
            ?: return ManagedDownloadOperationResult.Failed("Completed publication is missing MediaStore identity.")
        val completed = CompletedDownload(
            managedDownloadId = attempt.managedDownloadId,
            requestIdentity = attempt.requestIdentity,
            songRef = attempt.requestIdentity.songRef,
            requestedQuality = artifact.requestedQuality,
            resolvedQuality = artifact.resolvedQuality,
            providerRenditionHash = artifact.providerRenditionHash,
            containerFamily = artifact.containerFamily,
            extension = artifact.extension,
            mimeType = artifact.mimeType,
            mediaStoreAssetKey = assetKey,
            byteSize = artifact.byteSize,
            completedAtEpochMillis = now,
            presentation = attempt.presentation,
            availability = ManagedDownloadAvailability.Available,
        )
        return try {
            repository.commitCompleted(attempt.managedDownloadId, completed)
            runCatching { privatePartial.delete() }
            ManagedDownloadOperationResult.Completed(completed)
        } catch (error: Exception) {
            ManagedDownloadOperationResult.Failed(error.message)
        }
    }

    private fun DownloadSourceFailure.durableCategory(): String = when (this) {
        is DownloadSourceFailure.Transport -> "Transport"
        is DownloadSourceFailure.AccessRestricted -> "AccessRestricted:${access::class.simpleName}"
        DownloadSourceFailure.RiskVerificationRequired -> "RiskVerificationRequired"
        DownloadSourceFailure.SourceMissing -> "SourceMissing"
        is DownloadSourceFailure.InvalidSource -> "InvalidSource"
        DownloadSourceFailure.InvalidResponse -> "InvalidResponse"
        is DownloadSourceFailure.ProviderFailure -> "ProviderFailure"
    }

    private fun DownloadTransferFailure.durableCategory(): String = when (this) {
        is DownloadTransferFailure.Network -> "Network"
        is DownloadTransferFailure.PrematureEof -> "PrematureEof"
        is DownloadTransferFailure.SizeMismatch -> "SizeMismatch"
        is DownloadTransferFailure.InvalidRange -> "InvalidRange"
        is DownloadTransferFailure.Io -> "Io"
        DownloadTransferFailure.NoSourceCandidate -> "NoSourceCandidate"
    }
}
