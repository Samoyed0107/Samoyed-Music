package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

enum class ManagedDownloadPrivatePartialOwnership {
    Retained,
    CleanupOnly,
}

enum class ManagedDownloadMediaStoreOwnership {
    None,
    PendingOrNone,
    Finalized,
}

enum class ManagedDownloadRestartAction {
    ResumeTransfer,
    AwaitExplicitResume,
    PublishValidatedBytes,
    ReconcilePublication,
    CommitFinalizedPublication,
    RetryTransfer,
    RetryPublication,
    ReconcileCompleted,
}

enum class ManagedDownloadAttemptPhase(
    val privatePartialOwnership: ManagedDownloadPrivatePartialOwnership,
    val mediaStoreOwnership: ManagedDownloadMediaStoreOwnership,
    val restartAction: ManagedDownloadRestartAction,
) {
    TransferInProgress(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.None,
        ManagedDownloadRestartAction.ResumeTransfer,
    ),
    Paused(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.None,
        ManagedDownloadRestartAction.AwaitExplicitResume,
    ),
    TransferBytesComplete(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.None,
        ManagedDownloadRestartAction.PublishValidatedBytes,
    ),
    Publishing(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.PendingOrNone,
        ManagedDownloadRestartAction.ReconcilePublication,
    ),
    PublishedAwaitingDurableCommit(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.Finalized,
        ManagedDownloadRestartAction.CommitFinalizedPublication,
    ),
    FailedTransfer(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.None,
        ManagedDownloadRestartAction.RetryTransfer,
    ),
    FailedPublish(
        ManagedDownloadPrivatePartialOwnership.Retained,
        ManagedDownloadMediaStoreOwnership.PendingOrNone,
        ManagedDownloadRestartAction.RetryPublication,
    ),
    ;

    val completedVisible: Boolean get() = false
}

data class ManagedDownloadPresentationMetadata(
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
) {
    init {
        require(title.isNotBlank()) { "Managed Download title must not be blank." }
        require(artist.isNotBlank()) { "Managed Download artist must not be blank." }
        require(durationMs == null || durationMs >= 0L) { "Managed Download duration must be non-negative." }
    }
}

data class ManagedDownloadAttempt(
    val managedDownloadId: String,
    val requestIdentity: DownloadRequestIdentity,
    val presentation: ManagedDownloadPresentationMetadata,
    val partialPath: String,
    val phase: ManagedDownloadAttemptPhase,
    val resolvedQuality: AudioQuality? = null,
    val providerRenditionHash: String? = null,
    val containerFamily: DownloadContainerFamily? = null,
    val extension: String? = null,
    val expectedFileSize: Long? = null,
    val partialDescriptor: DownloadPartialDescriptor? = null,
    val mediaStoreAssetKey: MediaStoreAssetKey? = null,
    val updatedAtEpochMillis: Long,
    val failureDetail: String? = null,
    /** Stable, non-secret account ownership only. Never a session fence or transfer permit. */
    val accountNamespace: String? = null,
) {
    init {
        require(managedDownloadId.isNotBlank()) { "managedDownloadId must not be blank." }
        require(partialPath.isNotBlank()) { "Managed Download partial path must not be blank." }
        require(expectedFileSize == null || expectedFileSize >= 0L) { "Expected file size must be non-negative." }
        require(updatedAtEpochMillis >= 0L) { "updatedAtEpochMillis must be non-negative." }
        require(providerRenditionHash == null || providerRenditionHash.isNotBlank())
        require(extension == null || extension.isNotBlank() || containerFamily == DownloadContainerFamily.Unknown)
        require(accountNamespace == null || accountNamespace.matches(Regex("[0-9a-f]{64}")))
        require(accountNamespace == null || requestIdentity.backendProvenance ==
            com.wenking.samoyedmusic.core.remote.KugouBackendProvenance.Known(
                com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD))
        partialDescriptor?.let { partial ->
            require(partial.requestIdentity == requestIdentity) { "Partial request identity must match attempt identity." }
            require(partial.bytesStored >= 0L)
            resolvedQuality?.let { require(partial.resolvedQuality == it) { "Partial resolved quality must match attempt." } }
            providerRenditionHash?.let {
                require(partial.providerRenditionHash.equals(it, ignoreCase = true)) {
                    "Partial rendition identity must match attempt."
                }
            }
            containerFamily?.let { require(partial.containerFamily == it) { "Partial container must match attempt." } }
            extension?.let { require(partial.extension.equals(it, ignoreCase = true)) { "Partial extension must match attempt." } }
            expectedFileSize?.let { require(partial.expectedFileSize == it) { "Partial expected size must match attempt." } }
        }
        if (phase == ManagedDownloadAttemptPhase.TransferBytesComplete ||
            phase == ManagedDownloadAttemptPhase.Publishing ||
            phase == ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit ||
            phase == ManagedDownloadAttemptPhase.FailedPublish
        ) {
            require(resolvedQuality != null) { "$phase requires resolved quality." }
            require(!providerRenditionHash.isNullOrBlank()) { "$phase requires provider rendition identity." }
            require(containerFamily != null && containerFamily != DownloadContainerFamily.Unknown) {
                "$phase requires a publishable container."
            }
            require(!extension.isNullOrBlank()) { "$phase requires an extension." }
            require(expectedFileSize != null && expectedFileSize > 0L) { "$phase requires trusted expected size." }
            require(partialDescriptor != null) { "$phase requires a durable partial checkpoint." }
            require(partialDescriptor.bytesStored == expectedFileSize) { "$phase requires complete validated bytes." }
        }
        if (phase == ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit) {
            require(mediaStoreAssetKey != null) { "$phase requires an exact finalized MediaStore ticket." }
        }
        if (mediaStoreAssetKey != null) {
            require(phase == ManagedDownloadAttemptPhase.Publishing ||
                phase == ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit ||
                phase == ManagedDownloadAttemptPhase.FailedPublish
            ) { "MediaStore publication tickets belong only to publication phases." }
        }
    }

    val songRef: RemoteCatalogRef? get() = requestIdentity.songRef
    val completedVisible: Boolean get() = false
}

enum class ManagedDownloadAvailability {
    Available,
    Unverified,
    Missing,
}

data class CompletedDownload(
    val managedDownloadId: String,
    val requestIdentity: DownloadRequestIdentity,
    val songRef: RemoteCatalogRef?,
    val requestedQuality: AudioQuality,
    val resolvedQuality: AudioQuality,
    val providerRenditionHash: String,
    val containerFamily: DownloadContainerFamily,
    val extension: String,
    val mimeType: String,
    val mediaStoreAssetKey: MediaStoreAssetKey,
    val byteSize: Long,
    val completedAtEpochMillis: Long,
    val presentation: ManagedDownloadPresentationMetadata,
    val availability: ManagedDownloadAvailability,
) {
    init {
        require(managedDownloadId.isNotBlank())
        require(songRef == requestIdentity.songRef) { "Completed Song identity must match request identity." }
        require(requestedQuality == requestIdentity.requestedQuality) { "Completed requested quality must match request." }
        require(providerRenditionHash.isNotBlank())
        require(extension.isNotBlank())
        require(mimeType.isNotBlank())
        require(byteSize > 0L) { "Completed Download byte size must be positive." }
        require(completedAtEpochMillis >= 0L)
    }

    val completedVisible: Boolean get() = true
    val privatePartialOwnership: ManagedDownloadPrivatePartialOwnership
        get() = ManagedDownloadPrivatePartialOwnership.CleanupOnly
    val mediaStoreOwnership: ManagedDownloadMediaStoreOwnership
        get() = ManagedDownloadMediaStoreOwnership.Finalized
    val restartAction: ManagedDownloadRestartAction
        get() = ManagedDownloadRestartAction.ReconcileCompleted
    val contributesManagedLocalMembership: Boolean get() = availability != ManagedDownloadAvailability.Missing
}

data class ManagedDownloadPersistentState(
    val activeAttemptsById: Map<String, ManagedDownloadAttempt> = emptyMap(),
    val completedById: Map<String, CompletedDownload> = emptyMap(),
)

data class ValidatedDownloadArtifact(
    val requestIdentity: DownloadRequestIdentity,
    val requestedQuality: AudioQuality,
    val resolvedQuality: AudioQuality,
    val providerRenditionHash: String,
    val providerHashIsVerifiedChecksum: Boolean,
    val containerFamily: DownloadContainerFamily,
    val extension: String,
    val mimeType: String,
    val expectedFileSize: Long,
    val byteSize: Long,
    val partialDescriptor: DownloadPartialDescriptor,
)

enum class DownloadCompletionRejection {
    NotBytesComplete,
    MissingPartial,
    EmptyPartial,
    MissingExpectedSize,
    SizeMismatch,
    MissingCheckpoint,
    IdentityMismatch,
    QualityMismatch,
    UnsupportedContainer,
    ExtensionMismatch,
}

sealed interface DownloadCompletionValidation {
    data class Valid(val artifact: ValidatedDownloadArtifact) : DownloadCompletionValidation
    data class Rejected(val reason: DownloadCompletionRejection) : DownloadCompletionValidation
}

fun managedDownloadIdFor(requestIdentity: DownloadRequestIdentity): String = requestIdentity.stableId
