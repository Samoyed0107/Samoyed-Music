package com.wenking.samoyedmusic.feature.cloud.provider

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

data class CloudMembershipId(
    val accountIdentity: AccountIdentity,
    val providerKvId: String,
    val sessionNamespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
) {
    init {
        require(providerKvId.isNotBlank()) { "Cloud provider kv_id must be nonblank." }
    }
}

data class CloudProviderItem(
    val membershipId: CloudMembershipId,
    val canonicalSong: Song?,
    val providerHash: String?,
    val providerStandardHash: String?,
    val audioId: String?,
    val albumAudioId: String?,
    val rawFlag: String?,
    val sizeBytes: Long?,
    val fileName: String?,
    val providerTitle: String? = null,
    val providerArtist: String? = null,
    val providerAlbum: String? = null,
    val providerDurationMs: Long? = null,
    val providerBitrateRaw: String? = null,
)

data class CloudReadSnapshot(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val providerTotal: Long,
    val orderedItems: List<CloudProviderItem>,
    val providerListVersion: Long? = null,
) {
    init {
        require(providerTotal >= 0L)
        require(providerListVersion == null || providerListVersion >= 0L)
    }
}

sealed interface CloudReadFailure {
    data object Network : CloudReadFailure
    data object Timeout : CloudReadFailure
    data object RateLimited : CloudReadFailure
    data object InvalidResponse : CloudReadFailure
    data class ProviderFailure(val code: Int?, val message: String?) : CloudReadFailure
    data object SessionExpired : CloudReadFailure
    data class RiskVerificationRequired(val eventId: String? = null) : CloudReadFailure
    data object Stale : CloudReadFailure
}

sealed interface CloudReadResult {
    data class Success(val snapshot: CloudReadSnapshot) : CloudReadResult
    data class Failure(val failure: CloudReadFailure) : CloudReadResult
}
