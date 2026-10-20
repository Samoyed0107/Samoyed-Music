package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery

/** Explicit current-account fixture for legacy source contract tests; never dispatches HTTP. */
internal fun fixtureStandardAuthority(
    privilege: KugouDownloadPrivilegeDataSource,
): StandardDownloadPrivilegeAuthority = object : StandardDownloadPrivilegeAuthority {
    private val context = AuthenticatedRequestContext(
        AccountIdentity(AccountProvider.KUGOU, "42"), SessionGeneration(1), AccountProvider.KUGOU,
        AuthenticatedDeviceContext("fixture-mid", "fixture-uuid", "fixture-dfid", "fixture-device"),
        AuthenticatedRequestExecutor { error("Fixture must not dispatch credentials or HTTP") },
    )
    override suspend fun fetch(query: DownloadCapabilityQuery): RemoteDataResult<StandardDownloadPrivilegeSnapshot> =
        when (val result = privilege.fetch(query.providerContentHash)) {
            is RemoteDataResult.Failure -> result
            is RemoteDataResult.Success -> RemoteDataResult.Success(StandardDownloadPrivilegeSnapshot(result.value, context))
        }
    override fun isCurrent(snapshot: StandardDownloadPrivilegeSnapshot) = true
}
