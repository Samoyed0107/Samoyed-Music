package com.wenking.samoyedmusic.feature.cloud.provider

sealed interface CloudWriteFailure {
    data object AccountMismatch : CloudWriteFailure
    data object AuthorityMismatch : CloudWriteFailure
    data class ReadFailure(val failure: CloudReadFailure) : CloudWriteFailure
    data object InvalidAuthoritativeState : CloudWriteFailure
    data class ProviderRejected(val statusCode: Int?, val message: String? = null) : CloudWriteFailure
    data object Unexpected : CloudWriteFailure
}

sealed interface CloudDeleteAmbiguity {
    data object MembershipStillPresent : CloudDeleteAmbiguity
    data class ReadbackFailed(val failure: CloudReadFailure) : CloudDeleteAmbiguity
    data object CancelledAfterMutation : CloudDeleteAmbiguity
}

sealed interface CloudDeleteOutcome {
    val membershipId: CloudMembershipId

    data class Succeeded(override val membershipId: CloudMembershipId) : CloudDeleteOutcome
    data class NoOpAlreadySatisfied(override val membershipId: CloudMembershipId) : CloudDeleteOutcome
    data class Failed(
        override val membershipId: CloudMembershipId,
        val failure: CloudWriteFailure,
    ) : CloudDeleteOutcome

    data class Ambiguous(
        override val membershipId: CloudMembershipId,
        val reason: CloudDeleteAmbiguity,
    ) : CloudDeleteOutcome
}

enum class CloudDeletePhase {
    Preparing,
    Committing,
    Reconciling,
}

enum class CloudWriteSubmitResult {
    Accepted,
    Busy,
    LoginRequired,
}
