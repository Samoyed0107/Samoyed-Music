package com.wenking.samoyedmusic.feature.library

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.core.navigation.AppDestination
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
    fun recoveringPresentation_keepsProfileAndAccountSectionsVisibleAsTruthfulPlaceholders() {
        val presentation = recoveringMyPresentation(
            MyMusicSummaryProjection(
                favoriteSongCount = 88,
                recentSongCount = 3,
                localTrackCount = 5,
                cloudUploadedCount = 66,
            ),
        )

        assertTrue(presentation.profile.visible)
        assertFalse(presentation.profile.enabled)
        assertSame(RecoveringMyAction.Disabled, presentation.profile.action)
        assertEquals("账号恢复中", presentation.profile.identity.nickname)
        assertEquals("正在恢复登录状态", presentation.profile.identity.levelLabel)
        assertEquals("暂不可用", presentation.profile.identity.vipLabel)
        assertEquals(null, presentation.profile.avatarUrl)

        assertTrue(presentation.listeningRank.visible)
        assertFalse(presentation.listeningRank.enabled)
        assertSame(RecoveringMyAction.Disabled, presentation.listeningRank.action)
        assertEquals("我的听歌排行", presentation.listeningRank.title)
        assertEquals("账号恢复中", presentation.listeningRank.detail)

        assertTrue(presentation.createdPlaylists.visible)
        assertEquals("我创建的歌单", presentation.createdPlaylists.title)
        assertSame(RecoveringPlaylistContent.Placeholder, presentation.createdPlaylists.content)
        assertTrue(presentation.savedPlaylists.visible)
        assertEquals("我收藏的歌单", presentation.savedPlaylists.title)
        assertSame(RecoveringPlaylistContent.Placeholder, presentation.savedPlaylists.content)
    }

    @Test
    fun recoveringPresentation_exposesOnlyDeviceNavigationAndDisabledAccountActions() {
        val presentation = recoveringMyPresentation(
            MyMusicSummaryProjection(
                favoriteSongCount = 88,
                recentSongCount = 3,
                localTrackCount = 5,
                cloudUploadedCount = 66,
            ),
        )
        val entries = presentation.musicEntries.associateBy { it.entry.source }

        val favorite = requireNotNull(entries[MyMusicSource.AccountCollection])
        assertTrue(favorite.visible)
        assertFalse(favorite.enabled)
        assertSame(RecoveringMyAction.Disabled, favorite.action)
        assertEquals("账号恢复中", favorite.entry.countLabel)

        val recent = requireNotNull(entries[MyMusicSource.DevicePlaybackHistory])
        assertTrue(recent.visible)
        assertTrue(recent.enabled)
        assertEquals(
            RecoveringMyAction.Navigate(AppDestination.RecentPlayback),
            recent.action,
        )
        assertEquals("本设备 · 3首", recent.entry.countLabel)

        val local = requireNotNull(entries[MyMusicSource.DeviceLocalMedia])
        assertTrue(local.visible)
        assertTrue(local.enabled)
        assertEquals(
            RecoveringMyAction.Navigate(AppDestination.LocalDownload),
            local.action,
        )
        assertEquals("本设备 · 5首", local.entry.countLabel)

        val cloud = requireNotNull(entries[MyMusicSource.AccountPrivateCloud])
        assertTrue(cloud.visible)
        assertFalse(cloud.enabled)
        assertSame(RecoveringMyAction.Disabled, cloud.action)
        assertEquals("账号恢复中", cloud.entry.countLabel)

        assertEquals(4, entries.size)
    }

    @Test
    fun loggedInAndLoggedOutPresentationContractsRemainBehaviorallyFrozen() {
        listOf(
            MyCapability.Favorites,
            MyCapability.PrivateMusicCloud,
            MyCapability.ListeningRank,
            MyCapability.SyncedPlaylists,
        ).forEach { capability ->
            assertSame(
                MyCapabilityAccess.Available,
                resolveMyCapability(AccountSessionState.LoggedIn, capability),
            )
            assertTrue(
                resolveMyCapability(AccountSessionState.LoggedOut, capability)
                    is MyCapabilityAccess.LoginRequired,
            )
        }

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

    @Test
    fun liteLoggedIn_projectsAuthenticatedIdentityWithoutAdmittingUnsupportedPrivateCapabilities() {
        val state = loggedInState(KugouSessionNamespace.LITE, "lite-user")

        listOf(
            MyCapability.Profile,
            MyCapability.Favorites,
            MyCapability.SyncedPlaylists,
            MyCapability.ListeningRank,
            MyCapability.PrivateMusicCloud,
        ).forEach { capability ->
            assertSame(
                MyCapabilityAccess.NotSupported,
                resolveMyCapability(KugouBackend.LITE, state, capability),
            )
        }
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(KugouBackend.LITE, state, MyCapability.RecentPlayback),
        )
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(KugouBackend.LITE, state, MyCapability.LocalMedia),
        )
        assertEquals(
            "lite-user",
            (state as ProductionAuthState.LoggedIn).context.accountIdentity.nativeUserId,
        )
    }

    @Test
    fun standardLoggedIn_preservesAcceptedPrivateCapabilities() {
        val state = loggedInState(KugouSessionNamespace.STANDARD, "standard-user")
        listOf(
            MyCapability.Profile,
            MyCapability.Favorites,
            MyCapability.SyncedPlaylists,
            MyCapability.ListeningRank,
            MyCapability.PrivateMusicCloud,
        ).forEach { capability ->
            assertSame(
                MyCapabilityAccess.Available,
                resolveMyCapability(KugouBackend.STANDARD, state, capability),
            )
        }
    }

    @Test
    fun liteLoggedOut_requestsLiteSelectedLogin_butAuthenticatedUnsupportedNeverRequestsRelogin() {
        val loggedOut = resolveMyCapability(
            KugouBackend.LITE,
            ProductionAuthState.LoggedOut,
            MyCapability.Favorites,
        )
        assertTrue(loggedOut is MyCapabilityAccess.LoginRequired)
        assertEquals(
            AccountCapability.Favorites,
            (loggedOut as MyCapabilityAccess.LoginRequired).request.intendedCapability,
        )

        val loggedIn = resolveMyCapability(
            KugouBackend.LITE,
            loggedInState(KugouSessionNamespace.LITE, "lite-user"),
            MyCapability.Favorites,
        )
        assertSame(MyCapabilityAccess.NotSupported, loggedIn)
        assertEquals(null, loggedIn.loginRequestOrNull())
    }

    @Test
    fun validationAndReauthenticationStatesRemainDistinctFromLoggedOut() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "standard-user")
        assertSame(
            MyCapabilityAccess.ValidationPending,
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.Validating(identity),
                MyCapability.Profile,
            ),
        )
        assertSame(
            MyCapabilityAccess.TemporarilyUnavailable,
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
                MyCapability.Profile,
            ),
        )
        assertTrue(
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.ReAuthRequired(identity, AuthFailure.SessionExpired),
                MyCapability.Profile,
            ) is MyCapabilityAccess.ReAuthRequired,
        )
        assertTrue(
            accountProjectionStatusMessage(
                ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
            )!!.contains("不会视为已登出"),
        )
    }

    @Test
    fun sameNumericUidAcrossBackends_keepsCapabilityAdmissionBackendSpecific() {
        val standard = loggedInState(KugouSessionNamespace.STANDARD, "same-user")
        val lite = loggedInState(KugouSessionNamespace.LITE, "same-user")
        assertEquals(
            (standard as ProductionAuthState.LoggedIn).context.accountIdentity,
            (lite as ProductionAuthState.LoggedIn).context.accountIdentity,
        )
        assertFalse(standard.context.sessionGeneration == lite.context.sessionGeneration)
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(KugouBackend.STANDARD, standard, MyCapability.Favorites),
        )
        assertSame(
            MyCapabilityAccess.NotSupported,
            resolveMyCapability(KugouBackend.LITE, lite, MyCapability.Favorites),
        )
    }

    private fun loggedInState(
        namespace: KugouSessionNamespace,
        userId: String,
    ): ProductionAuthState = ProductionAuthState.LoggedIn(
        AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
            sessionGeneration = SessionGeneration(7, namespace),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", null, "android"),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
            sessionNamespace = namespace,
        ),
    )
}
