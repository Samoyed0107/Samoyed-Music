package com.wenking.samoyedmusic.playback

import java.io.IOException

internal enum class RemoteSourceOpenFailureKind {
    PRE_RESPONSE_HEADER_EOF,
}

internal data class RemoteSourceOpenAttemptContext(
    val occurrenceId: PlaybackQueueEntryId,
    val sourceAttemptId: Long,
    val deferredGeneration: Long,
) {
    init {
        require(sourceAttemptId > 0L)
        require(deferredGeneration >= 0L)
    }
}

internal data class RemoteSourceOpenFailureEvent(
    val context: RemoteSourceOpenAttemptContext,
    val kind: RemoteSourceOpenFailureKind,
    val nativeWindowSequenceNumber: Long? = null,
)

/** Travels with the failing MediaPeriod through Loader; it must not mutate Player from open(). */
internal class RemoteSourceOpenException(
    val event: RemoteSourceOpenFailureEvent,
    cause: IOException,
    val canRetryInPlace: Boolean,
) : IOException("Remote source terminated before an HTTP response", cause)

internal fun Throwable.remoteSourceOpenException(): RemoteSourceOpenException? =
    generateSequence(this) { it.cause }.filterIsInstance<RemoteSourceOpenException>().firstOrNull()

internal fun Throwable.remoteSourceOpenFailure(): RemoteSourceOpenFailureEvent? =
    remoteSourceOpenException()?.event

internal sealed interface FreshSourceRecoveryAdmission {
    data object Rejected : FreshSourceRecoveryAdmission
    data object Exhausted : FreshSourceRecoveryAdmission
    data class Accepted(
        val occurrenceId: PlaybackQueueEntryId,
        val failedAttemptId: Long,
    ) : FreshSourceRecoveryAdmission
}
