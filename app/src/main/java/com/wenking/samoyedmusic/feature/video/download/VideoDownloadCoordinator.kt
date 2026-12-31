package com.wenking.samoyedmusic.feature.video.download

import java.io.File
import java.util.UUID

sealed interface VideoDownloadCompletionResult {
    data class Completed(val completed: CompletedVideoDownload) : VideoDownloadCompletionResult
    data class Failed(val detail: String? = null) : VideoDownloadCompletionResult
    data class Rejected(val detail: String) : VideoDownloadCompletionResult
}

/** Feature-local Video completion owner; it deliberately does not depend on Audio Download ownership. */
class VideoDownloadCoordinator(
    private val repository: VideoDownloadRepository,
    private val publisher: VideoDownloadPublisher,
    private val publicationTokenFactory: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    suspend fun completeDurableBytes(
        managedVideoDownloadId: String,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val current = repository.getAttempt(managedVideoDownloadId)
            ?: return VideoDownloadCompletionResult.Rejected("Unknown managed Video Download attempt.")
        if (current.phase != VideoDownloadAttemptPhase.TransferBytesComplete) {
            return VideoDownloadCompletionResult.Rejected("Durable Video Download state is not TransferBytesComplete.")
        }
        val expected = current.identity.expectedTotalBytes
            ?: return VideoDownloadCompletionResult.Rejected("Durable expected Video byte size is unavailable.")
        val checkpoint = current.partial
            ?: return VideoDownloadCompletionResult.Rejected("Durable TransferBytesComplete checkpoint is missing.")
        return complete(
            managedVideoDownloadId = managedVideoDownloadId,
            transferResult = VideoDownloadTransferResult.BytesComplete(
                VideoDownloadTransferState(
                    identity = current.identity,
                    bytesTransferred = expected,
                    expectedBytes = expected,
                    partial = checkpoint,
                ),
            ),
            privatePartial = File(current.partialPath),
            nowEpochMillis = nowEpochMillis,
        )
    }

    suspend fun recoverPublication(
        managedVideoDownloadId: String,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val current = repository.getAttempt(managedVideoDownloadId)
            ?: return VideoDownloadCompletionResult.Rejected("Unknown managed Video Download attempt.")
        return when (current.phase) {
            VideoDownloadAttemptPhase.PublishingIntent -> recoverPublishingIntent(current, nowEpochMillis)
            VideoDownloadAttemptPhase.MediaStorePending,
            VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            -> recoverOwnedPublication(current, nowEpochMillis)
            else -> VideoDownloadCompletionResult.Rejected("Durable Video Download state is not a recoverable publication phase.")
        }
    }
    suspend fun complete(
        managedVideoDownloadId: String,
        transferResult: VideoDownloadTransferResult,
        privatePartial: File,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val current = repository.getAttempt(managedVideoDownloadId)
            ?: return VideoDownloadCompletionResult.Rejected("Unknown managed Video Download attempt.")
        if (current.ownedMediaStoreAsset != null) {
            return VideoDownloadCompletionResult.Rejected(
                "Managed Video Download already owns a MediaStore asset that must be reconciled before republishing.",
            )
        }
        if (current.phase == VideoDownloadAttemptPhase.PublishingIntent) {
            return recoverPublishingIntent(current, nowEpochMillis)
        }
        if (current.phase != VideoDownloadAttemptPhase.TransferBytesComplete) {
            return VideoDownloadCompletionResult.Rejected(
                "Durable Video Download state is not TransferBytesComplete.",
            )
        }
        val bytesComplete = transferResult as? VideoDownloadTransferResult.BytesComplete
            ?: return VideoDownloadCompletionResult.Rejected("Transient transfer result is not BytesComplete.")
        val state = bytesComplete.state
        if (state.identity != current.identity) {
            return VideoDownloadCompletionResult.Rejected("Transfer identity does not match durable managed Video Download identity.")
        }
        val expected = current.identity.expectedTotalBytes
            ?: return VideoDownloadCompletionResult.Rejected("Durable expected Video byte size is unavailable.")
        if (expected <= 0L) return VideoDownloadCompletionResult.Rejected("Durable expected Video byte size must be positive.")
        val durableCheckpoint = current.partial
            ?: return VideoDownloadCompletionResult.Rejected("Durable TransferBytesComplete checkpoint is missing.")
        val suppliedCheckpoint = state.partial
            ?: return VideoDownloadCompletionResult.Rejected("Transient BytesComplete checkpoint is missing.")
        if (
            state.expectedBytes != expected ||
            state.bytesTransferred != expected ||
            durableCheckpoint.expectedTotalBytes != expected ||
            durableCheckpoint.bytesStored != expected ||
            suppliedCheckpoint != durableCheckpoint
        ) {
            return VideoDownloadCompletionResult.Rejected("Transient BytesComplete does not exactly match durable completion evidence.")
        }
        val durablePartial = File(current.partialPath)
        if (privatePartial.absoluteFile.path != durablePartial.absoluteFile.path) {
            return VideoDownloadCompletionResult.Rejected("Caller partial path does not match durable Video Download ownership.")
        }
        val actualBytes = try {
            if (durablePartial.exists()) durablePartial.length() else 0L
        } catch (error: SecurityException) {
            return VideoDownloadCompletionResult.Rejected(error.message ?: "Unable to inspect durable Video partial.")
        }
        if (actualBytes != expected) {
            return VideoDownloadCompletionResult.Rejected("Durable Video partial size does not match verified bytes.")
        }
        val extension = current.identity.publicationExtension()
            ?: return failAttempt(current, nowEpochMillis, "Unsupported Video container for publication.")
        val mimeType = current.identity.publicationMimeType()
            ?: return failAttempt(current, nowEpochMillis, "Unsupported Video MIME mapping.")

        val publicationToken = publicationTokenFactory()
        val intent = VideoDownloadPublicationIntent(
            managedVideoDownloadId = current.managedVideoDownloadId,
            publicationToken = publicationToken,
            collectionUri = VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI,
            volumeName = VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME,
            relativePath = VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH,
            pendingDisplayName = publisher.pendingDisplayName(publicationToken, extension),
            finalDisplayName = finalDisplayName(current.presentation.title, extension),
            containerFamily = extension,
            extension = extension,
            mimeType = mimeType,
            presentation = current.presentation,
            expectedTotalBytes = expected,
        )
        val publishingIntent = current.copy(
            phase = VideoDownloadAttemptPhase.PublishingIntent,
            partial = durableCheckpoint,
            publicationIntent = intent,
            ownedMediaStoreAsset = null,
            publishedAsset = null,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        try {
            if (!repository.replaceAttemptIfCurrent(current, publishingIntent)) {
                return VideoDownloadCompletionResult.Failed(
                    "Video publication intent was superseded by newer durable operation state.",
                )
            }
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return VideoDownloadCompletionResult.Failed("Unable to persist Video publication intent: ${failure.message}")
        }

        return createPendingFromIntent(publishingIntent, nowEpochMillis)
    }

    private fun recoverPublishingIntent(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val intent = current.publicationIntent
            ?: return VideoDownloadCompletionResult.Rejected("PublishingIntent is missing durable locator evidence.")
        val lookup = try {
            publisher.findPending(intent)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return recordIntentFailure(current, nowEpochMillis, "Unable to recover pending MediaStore.Video row: ${failure.message}")
        }
        return when (lookup) {
            VideoDownloadPendingLookup.None -> createPendingFromIntent(current, nowEpochMillis)
            is VideoDownloadPendingLookup.One -> persistPendingAndContinue(current, lookup.asset, nowEpochMillis)
            is VideoDownloadPendingLookup.Ambiguous -> {
                val detail = "Publication intent matched ${lookup.matches} pending MediaStore.Video rows; exact ownership is ambiguous."
                val cleanup = current.copy(
                    phase = VideoDownloadAttemptPhase.CleanupRequired,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = detail,
                )
                try {
                    if (!repository.replaceAttemptIfCurrent(current, cleanup)) {
                        return VideoDownloadCompletionResult.Failed(
                            "$detail Durable operation state changed before CleanupRequired could be committed.",
                        )
                    }
                } catch (failure: Throwable) {
                    if (failure is Error) throw failure
                    return VideoDownloadCompletionResult.Failed("$detail Durable CleanupRequired write failed: ${failure.message}")
                }
                VideoDownloadCompletionResult.Failed(detail)
            }
        }
    }

    private fun createPendingFromIntent(
        publishingIntent: VideoDownloadAttempt,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val intent = requireNotNull(publishingIntent.publicationIntent)
        val owned = try {
            publisher.createPending(intent)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return recordIntentFailure(
                publishingIntent,
                nowEpochMillis,
                "MediaStore.Video insert was not proven complete: ${failure.message}",
            )
        }
        return persistPendingAndContinue(publishingIntent, owned, nowEpochMillis)
    }

    private fun persistPendingAndContinue(
        publishingIntent: VideoDownloadAttempt,
        owned: VideoOwnedMediaStoreAsset,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val pending = publishingIntent.copy(
            phase = VideoDownloadAttemptPhase.MediaStorePending,
            ownedMediaStoreAsset = owned,
            publishedAsset = null,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        try {
            if (!repository.replaceAttemptIfCurrent(publishingIntent, pending)) {
                val rollback = deleteOwned(owned)
                return VideoDownloadCompletionResult.Failed(
                    if (rollback.succeeded) {
                        "Pending MediaStore.Video row was superseded before durable ownership commit and was rolled back."
                    } else {
                        "Pending MediaStore.Video row was superseded before durable ownership commit; cleanup was not proven: ${rollback.detail}"
                    },
                )
            }
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            val rollback = deleteOwned(owned)
            if (rollback.succeeded) {
                val detail = "Unable to durably track owned MediaStore.Video row: ${failure.message}. Pending row was rolled back."
                try {
                    repository.replaceAttemptIfCurrent(
                        publishingIntent,
                        publishingIntent.copy(
                            updatedAtEpochMillis = nowEpochMillis,
                            failureDetail = detail,
                        ),
                    )
                } catch (storageFailure: Throwable) {
                    if (storageFailure is Error) throw storageFailure
                }
                return VideoDownloadCompletionResult.Failed(detail)
            }
            val detail = "Unable to durably track owned MediaStore.Video row: ${failure.message}. Cleanup was not proven: ${rollback.detail}"
            val cleanup = publishingIntent.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                ownedMediaStoreAsset = owned,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = detail,
            )
            val storageFailure = try {
                if (repository.replaceAttemptIfCurrent(publishingIntent, cleanup)) null else {
                    IllegalStateException("Durable operation state changed before CleanupRequired could be committed.")
                }
            } catch (storageFailure: Throwable) {
                if (storageFailure is Error) throw storageFailure
                storageFailure
            }
            return VideoDownloadCompletionResult.Failed(
                if (storageFailure == null) detail else "$detail Durable CleanupRequired write also failed: ${storageFailure.message}",
            )
        }

        return continuePendingPublication(pending, owned, nowEpochMillis)
    }

    private fun continuePendingPublication(
        pending: VideoDownloadAttempt,
        owned: VideoOwnedMediaStoreAsset,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val intent = requireNotNull(pending.publicationIntent)
        val durablePartial = File(pending.partialPath)
        val expected = intent.expectedTotalBytes
        val copied = try {
            publisher.copyIntoPending(owned, durablePartial)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return settlePublicationFailure(pending, owned, null, nowEpochMillis, "Video publication copy failed: ${failure.message}")
        }
        if (copied != expected) {
            return settlePublicationFailure(
                pending,
                owned,
                null,
                nowEpochMillis,
                "Published Video byte count $copied does not match expected $expected.",
            )
        }

        val published = try {
            publisher.finalizePending(owned, intent, copied)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return recoverAfterIndeterminateFinalization(pending, owned, nowEpochMillis, failure)
        }
        if (!published.matches(owned) || published.byteSize != expected) {
            return settlePublicationFailure(
                pending,
                owned,
                published,
                nowEpochMillis,
                "Finalized Video asset identity/size does not match the owned publication.",
            )
        }
        return persistPublishedAwaitingCommit(pending, published, nowEpochMillis)
    }

    private fun recoverAfterIndeterminateFinalization(
        pending: VideoDownloadAttempt,
        owned: VideoOwnedMediaStoreAsset,
        nowEpochMillis: Long,
        failure: Throwable,
    ): VideoDownloadCompletionResult {
        val intent = requireNotNull(pending.publicationIntent)
        val lookup = try {
            publisher.inspectOwned(owned, intent)
        } catch (inspectionFailure: Throwable) {
            if (inspectionFailure is Error) throw inspectionFailure
            return markCleanupRequired(
                pending,
                nowEpochMillis,
                "Video publication finalization failed (${failure.message}) and exact owned state could not be inspected: ${inspectionFailure.message}",
            )
        }
        return when (lookup) {
            is VideoOwnedPublicationLookup.Published -> persistPublishedAwaitingCommit(pending, lookup.asset, nowEpochMillis)
            is VideoOwnedPublicationLookup.Pending -> settlePublicationFailure(
                pending,
                owned,
                null,
                nowEpochMillis,
                "Video publication finalization failed before authoritative finalization: ${failure.message}",
            )
            VideoOwnedPublicationLookup.Missing -> recordMissingOwnedPublication(pending, nowEpochMillis)
            is VideoOwnedPublicationLookup.Inconsistent -> markCleanupRequired(
                pending,
                nowEpochMillis,
                "Video publication finalization failed and owned publication is inconsistent: ${lookup.detail}",
            )
        }
    }

    private fun recoverOwnedPublication(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val intent = current.publicationIntent
            ?: return VideoDownloadCompletionResult.Rejected("Owned publication recovery is missing durable publication intent.")
        val owned = current.ownedMediaStoreAsset
            ?: return VideoDownloadCompletionResult.Rejected("Owned publication recovery is missing the exact MediaStore asset.")
        val lookup = try {
            publisher.inspectOwned(owned, intent)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return VideoDownloadCompletionResult.Failed("Unable to inspect owned MediaStore.Video publication: ${failure.message}")
        }
        return when (lookup) {
            VideoOwnedPublicationLookup.Missing -> recordMissingOwnedPublication(current, nowEpochMillis)
            is VideoOwnedPublicationLookup.Inconsistent -> markCleanupRequired(
                current,
                nowEpochMillis,
                "Owned MediaStore.Video publication is inconsistent: ${lookup.detail}",
            )
            is VideoOwnedPublicationLookup.Pending -> {
                if (current.phase != VideoDownloadAttemptPhase.MediaStorePending) {
                    markCleanupRequired(
                        current,
                        nowEpochMillis,
                        "Durable publication claims finalization but the exact owned MediaStore.Video row is still pending.",
                    )
                } else if (lookup.asset != owned) {
                    markCleanupRequired(current, nowEpochMillis, "Recovered pending MediaStore.Video identity changed.")
                } else {
                    continuePendingPublication(current, owned, nowEpochMillis)
                }
            }
            is VideoOwnedPublicationLookup.Published -> persistPublishedAwaitingCommit(current, lookup.asset, nowEpochMillis)
        }
    }

    private fun persistPublishedAwaitingCommit(
        current: VideoDownloadAttempt,
        published: VideoPublishedAsset,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult {
        val owned = current.ownedMediaStoreAsset
            ?: return VideoDownloadCompletionResult.Rejected("Finalized publication recovery has no owned MediaStore asset.")
        val expected = current.identity.expectedTotalBytes
            ?: return VideoDownloadCompletionResult.Rejected("Finalized publication recovery has no durable expected byte size.")
        if (!published.matches(owned) || published.byteSize != expected) {
            return markCleanupRequired(current, nowEpochMillis, "Finalized owned Video publication identity/size is inconsistent.")
        }
        if (
            current.phase == VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit &&
            current.publishedAsset != null &&
            current.publishedAsset != published
        ) {
            return markCleanupRequired(current, nowEpochMillis, "Authoritative finalized Video publication differs from durable finalized evidence.")
        }
        val awaitingCommit = current.copy(
            phase = VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            publishedAsset = published,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        if (awaitingCommit != current) {
            try {
                if (!repository.replaceAttemptIfCurrent(current, awaitingCommit)) {
                    return VideoDownloadCompletionResult.Failed(
                        "Finalized Video publication was superseded before durable commit state could advance.",
                    )
                }
            } catch (failure: Throwable) {
                if (failure is Error) throw failure
                return VideoDownloadCompletionResult.Failed(
                    "Unable to durably record finalized Video publication: ${failure.message}",
                )
            }
        }
        val completed = CompletedVideoDownload(
            operationId = awaitingCommit.operationId,
            managedVideoDownloadId = awaitingCommit.managedVideoDownloadId,
            identity = awaitingCommit.identity,
            presentation = awaitingCommit.presentation,
            asset = published,
            completedAtEpochMillis = nowEpochMillis,
        )
        return try {
            if (!repository.commitCompletedIfCurrent(awaitingCommit, completed)) {
                return VideoDownloadCompletionResult.Failed(
                    "Completed Video publication was superseded before durable completion commit.",
                )
            }
            val durablePartial = File(awaitingCommit.partialPath)
            runCatching { if (durablePartial.exists()) durablePartial.delete() }
            VideoDownloadCompletionResult.Completed(completed)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            VideoDownloadCompletionResult.Failed("Durable completion commit failed: ${failure.message}")
        }
    }

    private fun recordMissingOwnedPublication(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
    ): VideoDownloadCompletionResult.Failed {
        val detail = "Exact owned MediaStore.Video publication no longer exists."
        repository.replaceAttemptIfCurrent(
            current,
            current.copy(
                phase = VideoDownloadAttemptPhase.FailedPublish,
                publicationIntent = null,
                ownedMediaStoreAsset = null,
                publishedAsset = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = detail,
            ),
        )
        return VideoDownloadCompletionResult.Failed(detail)
    }

    private fun markCleanupRequired(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadCompletionResult.Failed {
        repository.replaceAttemptIfCurrent(
            current,
            current.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = detail,
            ),
        )
        return VideoDownloadCompletionResult.Failed(detail)
    }

    fun prepareCancellation(
        managedVideoDownloadId: String,
        nowEpochMillis: Long,
    ): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        if (current.phase == VideoDownloadAttemptPhase.PublishingIntent && current.ownedMediaStoreAsset == null) {
            val intent = current.publicationIntent ?: return current
            val claimed = current.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Cancellation claimed Video publication intent cleanup.",
            )
            if (!repository.replaceAttemptIfCurrent(current, claimed)) {
                return currentAttempt(current.operationId)
            }
            val lookup = try {
                publisher.findPending(intent)
            } catch (failure: Throwable) {
                if (failure is Error) throw failure
                val cleanup = claimed.copy(
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = "Cancellation could not prove publication-intent cleanup: ${failure.message}",
                )
                return if (repository.replaceAttemptIfCurrent(claimed, cleanup)) {
                    cleanup
                } else {
                    currentAttempt(current.operationId)
                }
            }
            val next = when (lookup) {
                VideoDownloadPendingLookup.None -> claimed.copy(
                    phase = VideoDownloadAttemptPhase.FailedPublish,
                    publicationIntent = null,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = "Cancellation proved no pending MediaStore.Video row remained.",
                )
                is VideoDownloadPendingLookup.One -> {
                    val rollback = deleteOwned(lookup.asset)
                    if (rollback.succeeded) {
                        claimed.copy(
                            phase = VideoDownloadAttemptPhase.FailedPublish,
                            publicationIntent = null,
                            ownedMediaStoreAsset = null,
                            publishedAsset = null,
                            updatedAtEpochMillis = nowEpochMillis,
                            failureDetail = "Cancellation removed the pending MediaStore.Video row.",
                        )
                    } else {
                        claimed.copy(
                            phase = VideoDownloadAttemptPhase.CleanupRequired,
                            ownedMediaStoreAsset = lookup.asset,
                            updatedAtEpochMillis = nowEpochMillis,
                            failureDetail = "Cancellation requires cleanup for ${lookup.asset.contentUri}: ${rollback.detail}",
                        )
                    }
                }
                is VideoDownloadPendingLookup.Ambiguous -> claimed.copy(
                    phase = VideoDownloadAttemptPhase.CleanupRequired,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = "Cancellation found ${lookup.matches} pending MediaStore.Video rows for one publication intent.",
                )
            }
            return if (repository.replaceAttemptIfCurrent(claimed, next)) {
                next
            } else {
                currentAttempt(current.operationId)
            }
        }
        return if (current.ownedMediaStoreAsset != null) {
            cleanupOwnedPublication(managedVideoDownloadId, nowEpochMillis)
        } else {
            current
        }
    }

    fun cleanupOwnedPublication(
        managedVideoDownloadId: String,
        nowEpochMillis: Long,
    ): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        val owned = current.ownedMediaStoreAsset ?: return current
        val claimed = if (current.phase == VideoDownloadAttemptPhase.CleanupRequired) {
            current
        } else {
            val cleanup = current.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Cancellation claimed exact owned Video publication cleanup.",
            )
            if (!repository.replaceAttemptIfCurrent(current, cleanup)) {
                return currentAttempt(current.operationId)
            }
            cleanup
        }
        val rollback = deleteOwned(owned)
        val next = if (rollback.succeeded) {
            claimed.copy(
                phase = VideoDownloadAttemptPhase.FailedPublish,
                publicationIntent = null,
                ownedMediaStoreAsset = null,
                publishedAsset = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Recovered interrupted Video publication by deleting the owned MediaStore row.",
            )
        } else {
            claimed.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Interrupted Video publication still requires cleanup for ${owned.contentUri}: ${rollback.detail}",
            )
        }
        return if (repository.replaceAttemptIfCurrent(claimed, next)) {
            next
        } else {
            currentAttempt(current.operationId)
        }
    }

    private fun settlePublicationFailure(
        tracked: VideoDownloadAttempt,
        owned: VideoOwnedMediaStoreAsset,
        published: VideoPublishedAsset?,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadCompletionResult.Failed {
        val claimed = tracked.copy(
            phase = VideoDownloadAttemptPhase.CleanupRequired,
            ownedMediaStoreAsset = owned,
            publishedAsset = published,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = "$detail Exact owned Video publication cleanup claimed.",
        )
        val claimedDurably = try {
            repository.replaceAttemptIfCurrent(tracked, claimed)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return VideoDownloadCompletionResult.Failed(
                "$detail Unable to durably claim exact owned publication cleanup: ${failure.message}",
            )
        }
        if (!claimedDurably) {
            return VideoDownloadCompletionResult.Failed(
                "$detail Durable operation state changed before exact owned publication cleanup could be claimed.",
            )
        }
        val rollback = deleteOwned(owned)
        val next = if (rollback.succeeded) {
            claimed.copy(
                phase = VideoDownloadAttemptPhase.FailedPublish,
                publicationIntent = null,
                ownedMediaStoreAsset = null,
                publishedAsset = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = detail,
            )
        } else {
            claimed.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                ownedMediaStoreAsset = owned,
                publishedAsset = published,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "$detail Cleanup required for ${owned.contentUri}: ${rollback.detail}",
            )
        }
        val storageFailure = try {
            if (repository.replaceAttemptIfCurrent(claimed, next)) null else {
                IllegalStateException("Durable operation state changed before publication failure could be committed.")
            }
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            failure
        }
        val suffix = buildString {
            if (!rollback.succeeded) append(" Cleanup required for ${owned.contentUri}: ${rollback.detail}.")
            if (storageFailure != null) append(" Durable failure-state write also failed: ${storageFailure.message}.")
        }
        return VideoDownloadCompletionResult.Failed(detail + suffix)
    }

    private fun deleteOwned(asset: VideoOwnedMediaStoreAsset): DeleteOutcome = try {
        if (publisher.delete(asset)) DeleteOutcome(true, "deleted")
        else DeleteOutcome(false, "MediaStore delete returned no removed row")
    } catch (failure: Throwable) {
        if (failure is Error) throw failure
        DeleteOutcome(false, failure.message ?: failure::class.java.simpleName)
    }

    private fun failAttempt(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadCompletionResult.Failed {
        repository.replaceAttemptIfCurrent(
            current,
            current.copy(
                phase = VideoDownloadAttemptPhase.FailedTransfer,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = detail,
            ),
        )
        return VideoDownloadCompletionResult.Failed(detail)
    }

    private fun recordIntentFailure(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadCompletionResult.Failed {
        val durableFailure = try {
            if (
                repository.replaceAttemptIfCurrent(
                    current,
                    current.copy(
                        phase = VideoDownloadAttemptPhase.PublishingIntent,
                        ownedMediaStoreAsset = null,
                        publishedAsset = null,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = detail,
                    ),
                )
            ) {
                null
            } else {
                IllegalStateException("Durable operation state changed before publication failure detail could be committed.")
            }
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            failure
        }
        return VideoDownloadCompletionResult.Failed(
            if (durableFailure == null) detail else "$detail Durable intent failure detail write also failed: ${durableFailure.message}",
        )
    }

    private fun currentAttempt(operationId: VideoDownloadOperationId): VideoDownloadAttempt? =
        when (val snapshot = repository.getOperationSnapshot(operationId)) {
            is VideoDownloadOperationSnapshot.Active -> snapshot.attempt
            is VideoDownloadOperationSnapshot.Completed,
            VideoDownloadOperationSnapshot.Missing,
            -> null
        }

    private fun finalDisplayName(title: String, extension: String): String {
        val safeStem = title.trim()
            .map { character -> if (character == '/' || character == '\\' || character == '\u0000') '_' else character }
            .joinToString("")
            .trim()
            .ifBlank { "Video" }
        return "$safeStem.$extension"
    }

    private data class DeleteOutcome(val succeeded: Boolean, val detail: String)

    private fun VideoPublishedAsset.matches(owned: VideoOwnedMediaStoreAsset): Boolean =
        volumeName == owned.volumeName &&
            mediaStoreId == owned.mediaStoreId &&
            contentUri == owned.contentUri
}
