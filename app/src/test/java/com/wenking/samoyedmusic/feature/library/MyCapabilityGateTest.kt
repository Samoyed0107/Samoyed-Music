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
    fun liteLoggedIn_admitsProfileCollectionAndListeningRankReads_only() {
        val state = loggedInState(KugouSessionNamespace.LITE, "lite-user")

        listOf(
            MyCapability.Profile,
            MyCapability.Favorites,
            MyCapability.SyncedPlaylists,
            MyCapability.ListeningRank,
        ).forEach { capability ->
            assertSame(
                MyCapabilityAccess.Available,
                resolveMyCapability(KugouBackend.LITE, state, capability),
            )
        }
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(KugouBackend.LITE, state, MyCapability.PrivateMusicCloud),
        )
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
    fun liteListeningRankAndCloud_exposeTruthfulLoginValidationAndNamespaceStates() {
        val request = resolveMyCapability(KugouBackend.LITE, ProductionAuthState.LoggedOut, MyCapability.ListeningRank)
        assertTrue(request is MyCapabilityAccess.LoginRequired)
        assertEquals(
            AccountCapability.ListeningRank,
            (request as MyCapabilityAccess.LoginRequired).request.intendedCapability,
        )
        assertSame(
            MyCapabilityAccess.ValidationPending,
            resolveMyCapability(
                KugouBackend.LITE,
                ProductionAuthState.Restoring(AccountIdentity(AccountProvider.KUGOU, "lite-user")),
                MyCapability.ListeningRank,
            ),
        )
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(
                KugouBackend.LITE,
                loggedInState(KugouSessionNamespace.LITE, "lite-user"),
                MyCapability.PrivateMusicCloud,
            ),
        )
        val mismatched = loggedInState(KugouSessionNamespace.STANDARD, "same-user")
        assertTrue(
            resolveMyCapability(KugouBackend.LITE, mismatched, MyCapability.ListeningRank)
                is MyCapabilityAccess.TemporarilyUnavailable,
        )
        assertTrue(
            resolveMyCapability(KugouBackend.LITE, mismatched, MyCapability.PrivateMusicCloud)
                is MyCapabilityAccess.TemporarilyUnavailable,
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
    fun liteLoggedOut_requestsLiteSelectedLogin_andValidatedCollectionReadDoesNotRelogin() {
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
        assertSame(MyCapabilityAccess.Available, loggedIn)
        assertEquals(null, loggedIn.loginRequestOrNull())
    }

    @Test
    fun E08_nonValidatedAuthStates_haveDistinctPendingTransientAndReAuthPresentation() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "standard-user")
        listOf(
            ProductionAuthState.Restoring(identity),
            ProductionAuthState.Validating(identity),
        ).forEach { state ->
            assertSame(
                MyCapabilityAccess.ValidationPending,
                resolveMyCapability(
                    KugouBackend.STANDARD,
                    state,
                    MyCapability.Profile,
                ),
            )
        }
        val transient = resolveMyCapability(
            KugouBackend.STANDARD,
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
            MyCapability.Profile,
        )
        assertTrue(transient is MyCapabilityAccess.TemporarilyUnavailable)
        assertEquals(
            AccountCapability.Profile,
            requireNotNull((transient as MyCapabilityAccess.TemporarilyUnavailable).retryRequest).intendedCapability,
        )
        assertTrue(
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.ReAuthRequired(identity, AuthFailure.SessionExpired),
                MyCapability.Profile,
            ) is MyCapabilityAccess.ReAuthRequired,
        )
        assertTrue(
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.LoggedOut,
                MyCapability.Profile,
            ) is MyCapabilityAccess.LoginRequired,
        )
        assertEquals("账号验证中", accountProjectionStatusMessage(ProductionAuthState.Restoring(identity)))
        assertEquals(
            "账号状态暂时无法验证，请重试",
            accountProjectionStatusMessage(ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network)),
        )
        assertEquals(
            "登录状态已失效，请重新登录",
            accountProjectionStatusMessage(ProductionAuthState.ReAuthRequired(identity, AuthFailure.SessionExpired)),
        )
        assertTrue(ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network).canRetryMyValidation())
        assertFalse(ProductionAuthState.ValidationUnavailable(identity, AuthFailure.SessionExpired).canRetryMyValidation())
    }

    @Test
    fun riskDeviceAndGenericErrors_neverBecomePersistentThirdAccountPresentation() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "standard-user")
        listOf<ProductionAuthState>(
            ProductionAuthState.RiskVerificationRequired(identity, AuthFailure.RiskVerificationRequired()),
            ProductionAuthState.DeviceValidationRequired(identity, AuthFailure.DeviceValidationRequired()),
        ).forEach { state ->
            assertTrue(
                resolveMyCapability(
                    KugouBackend.STANDARD,
                    state,
                    MyCapability.Profile,
                ) is MyCapabilityAccess.ReAuthRequired,
            )
            assertEquals("登录状态已失效，请重新登录", accountProjectionStatusMessage(state))
        }
        assertTrue(
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.Error(AuthFailure.Timeout),
                MyCapability.Profile,
            ) is MyCapabilityAccess.TemporarilyUnavailable,
        )
        assertEquals(
            "账号服务暂时不可用",
            accountProjectionStatusMessage(ProductionAuthState.Error(AuthFailure.Timeout)),
        )
    }

    @Test
    fun legacyRecoveringSessionState_projectsAccountCapabilitiesThroughExistingLoginEntry() {
        listOf(
            MyCapability.Favorites,
            MyCapability.PrivateMusicCloud,
            MyCapability.ListeningRank,
            MyCapability.SyncedPlaylists,
        ).forEach { capability ->
            assertTrue(
                resolveMyCapability(AccountSessionState.Recovering, capability)
                    is MyCapabilityAccess.LoginRequired,
            )
        }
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
            MyCapabilityAccess.Available,
            resolveMyCapability(KugouBackend.LITE, lite, MyCapability.Favorites),
        )
        assertFalse(standard.context.sessionGeneration == lite.context.sessionGeneration)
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
