package com.wenking.samoyedmusic.playback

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
)

internal sealed interface FreshSourceRecoveryAdmission {
    data object Rejected : FreshSourceRecoveryAdmission
    data object Exhausted : FreshSourceRecoveryAdmission
    data class Accepted(
        val occurrenceId: PlaybackQueueEntryId,
        val failedAttemptId: Long,
    ) : FreshSourceRecoveryAdmission
}
