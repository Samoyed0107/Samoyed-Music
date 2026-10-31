package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacitySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCapacityUiProjectionTest {
    @Test
    fun availableCapacityProjectsRealUsedAndTotalInsteadOfFixedDemoQuota() {
        val state = CloudCapacityState.Available(snapshot(1_000_000_000L, 10_000_000_000L), 1L)
        val subtitle = cloudCapacityHeaderSubtitle(AccountSessionState.LoggedIn, state)

        assertTrue(subtitle.contains("1.0 GB"))
        assertTrue(subtitle.contains("10.0 GB"))
        assertFalse(subtitle.contains("60 GB"))
    }

    @Test
    fun partialCapacityDoesNotInventMissingTotal() {
        val state = CloudCapacityState.Partial(snapshot(1_000_000_000L, null), 1L)
        assertEquals(
            "已使用 1.0 GB",
            cloudCapacityHeaderSubtitle(AccountSessionState.LoggedIn, state),
        )
    }

    @Test
    fun unavailableAndLoggedOutKeepTruthfulFallbackText() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "42")
        val generation = SessionGeneration(1, KugouSessionNamespace.STANDARD)
        assertEquals(
            "容量信息暂不可用",
            cloudCapacityHeaderSubtitle(
                AccountSessionState.LoggedIn,
                CloudCapacityState.Unavailable(identity, generation, 1L),
            ),
        )
        assertEquals(
            "账号音乐能力",
            cloudCapacityHeaderSubtitle(AccountSessionState.LoggedOut, CloudCapacityState.Idle),
        )
    }

    private fun snapshot(
        used: Long?,
        total: Long?,
    ) = CloudCapacitySnapshot(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionNamespace = KugouSessionNamespace.STANDARD,
        sessionGeneration = SessionGeneration(1, KugouSessionNamespace.STANDARD),
        usedBytes = used,
        totalBytes = total,
    )
}
