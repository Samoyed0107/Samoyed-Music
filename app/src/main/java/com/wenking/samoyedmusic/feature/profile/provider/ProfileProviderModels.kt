package com.wenking.samoyedmusic.feature.profile.provider

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity

enum class ProfileGender { Female, Male, Unknown }

/** Only fields established by the authenticated self-profile response. */
data class ProfileProviderSnapshot(
    val accountIdentity: AccountIdentity,
    val providerReturnedUserId: String? = null,
    val nickname: String? = null,
    val avatarUrl: String? = null,
    val backgroundUrl: String? = null,
    val staticBackgroundUrl: String? = null,
    val signature: String? = null,
    val gender: ProfileGender? = null,
    val birthday: String? = null,
    val province: String? = null,
    val city: String? = null,
    val username: String? = null,
    val registrationTime: String? = null,
    val followingCount: Long? = null,
    val followerCount: Long? = null,
    val visitorCount: Long? = null,
)

sealed interface ProfileFailure {
    data object Network : ProfileFailure
    data object Timeout : ProfileFailure
    data object RateLimited : ProfileFailure
    data object InvalidResponse : ProfileFailure
    data object AccountIdentityMismatch : ProfileFailure
    data object SessionExpired : ProfileFailure
    data class RiskVerificationRequired(val eventId: String) : ProfileFailure
    data class ProviderFailure(val code: Int?, val message: String?) : ProfileFailure
}

sealed interface ProfileResult {
    data class Success(val snapshot: ProfileProviderSnapshot) : ProfileResult
    data class Failure(val error: ProfileFailure) : ProfileResult
}
