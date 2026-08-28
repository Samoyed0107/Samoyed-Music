package com.kugouconcept.pad.feature.library

import com.kugouconcept.pad.feature.account.session.AccountCapability
import com.kugouconcept.pad.feature.account.session.AccountSessionState
import com.kugouconcept.pad.feature.account.session.LoginOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class MyCapabilityGateTest {
    @Test
    fun recentAndLocalRemainAvailableLoggedOut() {
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(AccountSessionState.LoggedOut, MyCapability.RecentPlayback),
        )
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(AccountSessionState.LoggedOut, MyCapability.LocalMedia),
        )
    }

    @Test
    fun accountCapabilitiesRequestLoginWithOriginAndIntent() {
        val expected = mapOf(
            MyCapability.Favorites to AccountCapability.Favorites,
            MyCapability.PrivateMusicCloud to AccountCapability.PrivateMusicCloud,
            MyCapability.ListeningRank to AccountCapability.ListeningRank,
            MyCapability.SyncedPlaylists to AccountCapability.SyncedPlaylists,
        )

        expected.forEach { (capability, intendedCapability) ->
            val result = resolveMyCapability(AccountSessionState.LoggedOut, capability)
            val request = (result as MyCapabilityAccess.LoginRequired).request

            assertEquals(LoginOrigin.My, request.origin)
            assertEquals(intendedCapability, request.intendedCapability)
        }
    }

    @Test
    fun allMyCapabilitiesAreAvailableLoggedInExceptDeferredImport() {
        MyCapability.entries
            .filterNot { it == MyCapability.ImportPlaylist }
            .forEach { capability ->
                assertSame(
                    MyCapabilityAccess.Available,
                    resolveMyCapability(AccountSessionState.LoggedIn, capability),
                )
            }
    }

    @Test
    fun importPlaylistRemainsUnavailable() {
        listOf(
            AccountSessionState.LoggedIn,
            AccountSessionState.LoggedOut,
        ).forEach { sessionState ->
            assertSame(
                MyCapabilityAccess.Unavailable,
                resolveMyCapability(sessionState, MyCapability.ImportPlaylist),
            )
        }
    }

    @Test
    fun loggedOutIsCapabilityGatingAndNotAnErrorState() {
        val result = resolveMyCapability(AccountSessionState.LoggedOut, MyCapability.Favorites)

        assertFalse(result is MyCapabilityAccess.Unavailable)
        assertEquals(MyCapabilityAccess.LoginRequired::class, result::class)
    }
}
