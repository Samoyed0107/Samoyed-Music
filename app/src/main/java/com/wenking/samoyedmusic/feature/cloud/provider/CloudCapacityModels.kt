package com.wenking.samoyedmusic.feature.cloud.provider

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

data class CloudCapacitySnapshot(
    val accountIdentity: AccountIdentity,
    val sessionNamespace: KugouSessionNamespace,
    val sessionGeneration: SessionGeneration,
    val usedBytes: Long?,
    val totalBytes: Long?,
    val providerListVersion: Long? = null,
) {
    init {
        require(usedBytes == null || usedBytes >= 0L)
        require(totalBytes == null || totalBytes > 0L)
        require(providerListVersion == null || providerListVersion >= 0L)
        require(usedBytes != null || totalBytes != null)
        require(sessionGeneration.namespace == sessionNamespace)
    }

    val availableBytes: Long?
        get() = if (usedBytes != null && totalBytes != null) {
            (totalBytes - usedBytes).coerceAtLeast(0L)
        } else {
            null
        }

    val usageFraction: Float?
        get() = if (usedBytes != null && totalBytes != null) {
            (usedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat()
        } else {
            null
        }
}

sealed interface CloudCapacityFailure {
    data object Network : CloudCapacityFailure
    data object Timeout : CloudCapacityFailure
    data object RateLimited : CloudCapacityFailure
    data object InvalidResponse : CloudCapacityFailure
    data object SessionExpired : CloudCapacityFailure
    data object Stale : CloudCapacityFailure
    data class ProviderFailure(val code: Int?, val message: String?) : CloudCapacityFailure
}

sealed interface CloudCapacityResult {
    data class Success(val snapshot: CloudCapacitySnapshot) : CloudCapacityResult
    data object Unavailable : CloudCapacityResult
    data class Failure(val failure: CloudCapacityFailure) : CloudCapacityResult
}

fun interface CloudCapacityRepository {
    suspend fun load(
        context: AuthenticatedRequestContext,
        providerListVersion: Long?,
    ): CloudCapacityResult
}
