package com.wenking.samoyedmusic.feature.library

import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
    fun loggedOutMusicCardsKeepDeviceEntriesAvailableAndGateAccountEntries() {
        val entries = MyMusicSummaryProjection(
            favoriteSongCount = 8,
            recentSongCount = 3,
            localTrackCount = 5,
            cloudUploadedCount = 13,
        ).entries.associateBy(MyMusicEntry::source)

        val recent = requireNotNull(entries[MyMusicSource.DevicePlaybackHistory])
        val local = requireNotNull(entries[MyMusicSource.DeviceLocalMedia])
        val favorites = requireNotNull(entries[MyMusicSource.AccountCollection])
        val cloud = requireNotNull(entries[MyMusicSource.AccountPrivateCloud])

        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(AccountSessionState.LoggedOut, recent.capability()),
        )
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(AccountSessionState.LoggedOut, local.capability()),
        )
        assertTrue(
            resolveMyCapability(AccountSessionState.LoggedOut, favorites.capability())
                is MyCapabilityAccess.LoginRequired,
        )
        assertTrue(
            resolveMyCapability(AccountSessionState.LoggedOut, cloud.capability())
                is MyCapabilityAccess.LoginRequired,
        )
    }

    @Test
    fun loggedOutMusicCardsUseLiveDeviceCountsAndStableAccountPrompts() {
        val entries = MyMusicSummaryProjection(
            favoriteSongCount = 8,
            recentSongCount = 3,
            localTrackCount = 5,
            cloudUploadedCount = 13,
        ).entries.associateBy(MyMusicEntry::source)

        assertEquals(
            "本设备 · 3首",
            requireNotNull(entries[MyMusicSource.DevicePlaybackHistory]).loggedOutDetailLabel(),
        )
        assertEquals(
            "本设备 · 5首",
            requireNotNull(entries[MyMusicSource.DeviceLocalMedia]).loggedOutDetailLabel(),
        )
        assertEquals(
            "登录后同步",
            requireNotNull(entries[MyMusicSource.AccountCollection]).loggedOutDetailLabel(),
        )
        assertEquals(
            "登录后查看",
            requireNotNull(entries[MyMusicSource.AccountPrivateCloud]).loggedOutDetailLabel(),
        )
    }

    @Test
    fun loggedOutCardRenderingAndClicksUseTheCapabilityMatrix() {
        val library = File("src/main/java/com/wenking/samoyedmusic/feature/library/LibraryScreen.kt").readText()

        assertTrue(library.contains("resolveMyCapability(sessionState, entry.capability())"))
        assertTrue(library.contains("MyCapabilityAccess.Available -> onMusicEntryClick(entry.destination())"))
        assertTrue(library.contains("if (loggedOut && entry.capability().requiresAccount)"))
        assertTrue(library.contains("entry.loggedOutDetailLabel()"))
        assertTrue(library.contains("MyMusicSource.DevicePlaybackHistory -> AppDestination.RecentPlayback"))
        assertTrue(library.contains("MyMusicSource.DeviceLocalMedia -> AppDestination.LocalDownload"))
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
    fun recoveringSession_keepsDeviceCapabilitiesAvailable_withoutOfferingAccountRelogin() {
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(AccountSessionState.Recovering, MyCapability.RecentPlayback),
        )
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(AccountSessionState.Recovering, MyCapability.LocalMedia),
        )
        listOf(
            MyCapability.Favorites,
            MyCapability.PrivateMusicCloud,
            MyCapability.ListeningRank,
            MyCapability.SyncedPlaylists,
        ).forEach { capability ->
            assertSame(
                MyCapabilityAccess.Unavailable,
                resolveMyCapability(AccountSessionState.Recovering, capability),
            )
        }
    }

    @Test
    fun importPlaylistRemainsUnavailable() {
        listOf(
            AccountSessionState.LoggedIn,
            AccountSessionState.LoggedOut,
            AccountSessionState.Recovering,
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
