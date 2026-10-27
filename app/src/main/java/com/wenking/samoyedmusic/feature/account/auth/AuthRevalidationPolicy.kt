package com.wenking.samoyedmusic.feature.account.auth

enum class AuthRevalidationTrigger {
    NetworkRegained,
    AppForeground,
    ExplicitMyRetry,
}

data class AuthRevalidationPolicy(
    val baseDelayMillis: Long = 1_000L,
    val maxDelayMillis: Long = 30_000L,
    val rateLimitedDelayMillis: Long = 60_000L,
) {
    init {
        require(baseDelayMillis > 0L)
        require(maxDelayMillis >= baseDelayMillis)
        require(rateLimitedDelayMillis >= baseDelayMillis)
    }

    fun delayAfterFailure(consecutiveFailures: Int, failure: AuthFailure): Long {
        require(consecutiveFailures > 0)
        var delay = baseDelayMillis
        repeat((consecutiveFailures - 1).coerceAtMost(62)) {
            delay = (delay * 2L).coerceAtMost(maxDelayMillis)
        }
        return if (failure == AuthFailure.RateLimited) {
            maxOf(delay, rateLimitedDelayMillis)
        } else {
            delay
        }
    }
}

internal fun AuthFailure.isRetryableSessionValidationFailure(): Boolean = when (this) {
    AuthFailure.Network,
    AuthFailure.Timeout,
    AuthFailure.RateLimited,
    is AuthFailure.ProviderFailure,
    AuthFailure.InvalidResponse,
    AuthFailure.AccessDenied,
    AuthFailure.SecureValidationUnavailable,
    -> true

    AuthFailure.InvalidCredentials,
    AuthFailure.ChallengeExpired,
    is AuthFailure.RiskVerificationRequired,
    is AuthFailure.DeviceValidationRequired,
    AuthFailure.SessionExpired,
    AuthFailure.ReAuthRequired,
    AuthFailure.ProviderSessionRevoked,
    AuthFailure.RemoteDeviceKick,
    AuthFailure.AccountIdentityMismatch,
    -> false
}
