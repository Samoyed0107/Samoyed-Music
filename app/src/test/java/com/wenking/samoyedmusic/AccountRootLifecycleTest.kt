package com.wenking.samoyedmusic

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AccountRootLifecycleTest {
    @Test
    fun logoutAndAccountSwitchHideOldAccountContentSynchronously() {
        val accountA = context("account-a", 1)
        val accountB = context("account-b", 1)
        val content = content(accountA)

        assertSame(content, accountLibraryStateForCurrentContext(content, accountA))
        assertEquals(AccountLibraryState.Idle, accountLibraryStateForCurrentContext(content, null))
        assertEquals(AccountLibraryState.Idle, accountLibraryStateForCurrentContext(content, accountB))
    }

    @Test
    fun sameAccountNewSessionGenerationCannotSeeOldGenerationSnapshot() {
        val first = context("account-a", 1)
        val next = context("account-a", 2)
        val content = content(first)

        assertEquals(AccountLibraryState.Idle, accountLibraryStateForCurrentContext(content, next))
    }

    private fun content(context: AuthenticatedRequestContext) = AccountLibraryState.Content(
        AccountLibrarySnapshot(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            totalVersion = 1,
            playlists = emptyList(),
            favorites = null,
        ),
    )

    private fun context(userId: String, generation: Long) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
        sessionGeneration = SessionGeneration(generation),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", null, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
    )
}
