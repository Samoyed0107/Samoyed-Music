package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendPrivateAuthorityTest {
    @Test
    fun liteSelected_neverPresentsStandardLoggedInAsLitePrivateAuthority() {
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
        assertEquals(
            AccountSessionState.LoggedOut,
            accountPrivateSessionProjection(KugouBackend.LITE, AccountSessionState.LoggedIn),
        )
    }

    @Test
    fun privateAuthorityValue_isFailClosedForLite_andPreservedForStandard() {
        val marker = "standard-private-authority"
        assertEquals(marker, accountPrivateAuthorityOrNull(KugouBackend.STANDARD, marker))
        assertEquals(null, accountPrivateAuthorityOrNull(KugouBackend.LITE, marker))
    }

    @Test
    fun standardSelected_behaviorIsUnchanged() {
        assertTrue(accountPrivateAuthorityAvailable(KugouBackend.STANDARD))
        listOf(
            AccountSessionState.LoggedIn,
            AccountSessionState.Recovering,
            AccountSessionState.LoggedOut,
        ).forEach { state ->
            assertEquals(state, accountPrivateSessionProjection(KugouBackend.STANDARD, state))
        }
    }
}
