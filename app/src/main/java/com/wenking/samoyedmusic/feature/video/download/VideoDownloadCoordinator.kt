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
            pendingDisplayName = ".samoyed_pending_$publicationToken.$extension",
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
            repository.putAttempt(publishingIntent)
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
                    repository.putAttempt(cleanup)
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
        val intent = requireNotNull(publishingIntent.publicationIntent)
        val pending = publishingIntent.copy(
            phase = VideoDownloadAttemptPhase.MediaStorePending,
            ownedMediaStoreAsset = owned,
            publishedAsset = null,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        try {
            repository.putAttempt(pending)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            val rollback = deleteOwned(owned)
            if (rollback.succeeded) {
                val detail = "Unable to durably track owned MediaStore.Video row: ${failure.message}. Pending row was rolled back."
                try {
                    repository.putAttempt(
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
                repository.putAttempt(cleanup)
                null
            } catch (storageFailure: Throwable) {
                if (storageFailure is Error) throw storageFailure
                storageFailure
            }
            return VideoDownloadCompletionResult.Failed(
                if (storageFailure == null) detail else "$detail Durable CleanupRequired write also failed: ${storageFailure.message}",
            )
        }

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
            return settlePublicationFailure(pending, owned, null, nowEpochMillis, "Video publication finalization failed: ${failure.message}")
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

        val awaitingCommit = pending.copy(
            phase = VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            publishedAsset = published,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        try {
            repository.putAttempt(awaitingCommit)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return settlePublicationFailure(
                pending,
                owned,
                published,
                nowEpochMillis,
                "Unable to durably record finalized Video publication: ${failure.message}",
            )
        }

        val completed = CompletedVideoDownload(
            managedVideoDownloadId = pending.managedVideoDownloadId,
            identity = pending.identity,
            presentation = pending.presentation,
            asset = published,
            completedAtEpochMillis = nowEpochMillis,
        )
        return try {
            repository.commitCompleted(pending.managedVideoDownloadId, completed)
            runCatching { if (durablePartial.exists()) durablePartial.delete() }
            VideoDownloadCompletionResult.Completed(completed)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            settlePublicationFailure(
                awaitingCommit,
                owned,
                published,
                nowEpochMillis,
                "Durable completion commit failed: ${failure.message}",
            )
        }
    }

    fun cleanupOwnedPublication(
        managedVideoDownloadId: String,
        nowEpochMillis: Long,
    ): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        val owned = current.ownedMediaStoreAsset ?: return current
        val rollback = deleteOwned(owned)
        val next = if (rollback.succeeded) {
            current.copy(
                phase = VideoDownloadAttemptPhase.FailedPublish,
                publicationIntent = null,
                ownedMediaStoreAsset = null,
                publishedAsset = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Recovered interrupted Video publication by deleting the owned MediaStore row.",
            )
        } else {
            current.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Interrupted Video publication still requires cleanup for ${owned.contentUri}: ${rollback.detail}",
            )
        }
        repository.putAttempt(next)
        return next
    }

    private fun settlePublicationFailure(
        tracked: VideoDownloadAttempt,
        owned: VideoOwnedMediaStoreAsset,
        published: VideoPublishedAsset?,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadCompletionResult.Failed {
        val rollback = deleteOwned(owned)
        val next = if (rollback.succeeded) {
            tracked.copy(
                phase = VideoDownloadAttemptPhase.FailedPublish,
                publicationIntent = null,
                ownedMediaStoreAsset = null,
                publishedAsset = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = detail,
            )
        } else {
            tracked.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                ownedMediaStoreAsset = owned,
                publishedAsset = published,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "$detail Cleanup required for ${owned.contentUri}: ${rollback.detail}",
            )
        }
        val storageFailure = try {
            repository.putAttempt(next)
            null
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
        repository.putAttempt(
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
            repository.putAttempt(
                current.copy(
                    phase = VideoDownloadAttemptPhase.PublishingIntent,
                    ownedMediaStoreAsset = null,
                    publishedAsset = null,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = detail,
                ),
            )
            null
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            failure
        }
        return VideoDownloadCompletionResult.Failed(
            if (durableFailure == null) detail else "$detail Durable intent failure detail write also failed: ${durableFailure.message}",
        )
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
