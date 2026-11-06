package com.wenking.samoyedmusic.feature.account.auth

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRootConvergenceContractTest {
    private fun source(path: String): String = File("src/main/$path").readText()

    @Test
    fun productionRootHasTwoNamespaceAuthoritiesAndNoSavedLoginAuthority() {
        val activity = source("java/com/wenking/samoyedmusic/MainActivity.kt")
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val session = source("java/com/wenking/samoyedmusic/feature/account/session/AccountSession.kt")
        val rootOwner = File("src/main/java/com/wenking/samoyedmusic/feature/account/auth/ProductionAuthRootViewModel.kt")
        val runtimeOwner = File("src/main/java/com/wenking/samoyedmusic/feature/account/auth/ProductionAuthRuntime.kt")
        val controllerOwner = File("src/main/java/com/wenking/samoyedmusic/feature/account/auth/ProductionAuthController.kt")

        assertTrue(rootOwner.exists())
        assertTrue(runtimeOwner.exists())
        val root = rootOwner.takeIf(File::exists)?.readText().orEmpty()
        val runtime = runtimeOwner.takeIf(File::exists)?.readText().orEmpty()
        val controller = controllerOwner.takeIf(File::exists)?.readText().orEmpty()
        assertEquals(0, Regex("ProductionAuthController\\(").findAll(root).count())
        assertEquals(2, Regex("ProductionAuthController\\(").findAll(runtime).count())
        assertEquals(1, Regex("ProductionAuthRootViewModel by viewModels").findAll(activity).count())
        assertTrue(app.contains("authState.toAccountSessionState()"))
        assertTrue(root.contains("ProductionAuthRuntimes.production(application)"))
        assertTrue(root.contains("standardRuntime.state.collect"))
        assertTrue(root.contains("liteRuntime.state.collect"))
        assertTrue(root.contains("get() = standardRuntime.authenticatedRequestContext"))
        assertTrue(root.contains("standardRuntime.logout()"))
        assertTrue(root.contains("liteRuntime.logout()"))
        assertTrue(runtime.contains("controller.initialRuntimeSnapshot()"))
        assertTrue(runtime.contains("secureSessionValidator = KugouStandardSecureSessionValidator(standardGateway)"))
        assertTrue(runtime.contains("secureSessionValidator = liteGateway"))
        assertTrue(controller.contains("credentialStore.load()?.accountIdentity?.let"))
        assertTrue(runtime.contains("controller.restore()"))
        assertTrue(root.contains("standardLoginStateOwner = newLoginStateOwner(backend)"))
        assertTrue(root.contains("liteLoginStateOwner = newLoginStateOwner(backend)"))
        assertTrue(runtime.contains("credentialStore: NamespacedAccountCredentialStore"))
        assertTrue(runtime.contains("KugouSessionNamespace.LITE"))
        assertFalse(session.contains("\"logged_in\""))
        assertFalse(session.contains("fun markLoggedIn"))
        assertFalse(session.contains("fun markLoggedOut"))
    }

    @Test
    fun productionLoginRouteUsesRealAuthAndLiteSmsProductionOperations() {
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val productionLogin = source("java/com/wenking/samoyedmusic/feature/account/login/ProductionLoginScreen.kt")

        val loginRoute = navigation.substringAfter("composable(AppDestination.Login.route)")
            .substringBefore("composable(AppDestination.Settings.route)")
        assertTrue(loginRoute.contains("ProductionLoginScreen("))
        assertFalse(Regex("(?<!Production)LoginScreen\\s*\\(").containsMatchIn(loginRoute))
        listOf("submitFakeLogin", "markFakeQrScanned", "requestFakeCode")
            .forEach { fake -> assertFalse(fake, loginRoute.contains(fake)) }
        assertTrue(productionLogin.contains("LoginMode.Phone -> ProductionPhoneLoginContent"))
        assertTrue(productionLogin.contains("onRequestCode = { scope.launch { owner.sendSmsCode() } }"))
        assertTrue(productionLogin.contains("onLogin = { scope.launch { owner.submitSmsLogin() } }"))
        listOf(
            "ProductionAuthState.Restoring",
            "ProductionAuthState.Validating",
            "ProductionAuthState.ReAuthRequired",
            "ProductionAuthState.RiskVerificationRequired",
            "ProductionAuthState.DeviceValidationRequired",
            "ProductionAuthState.ValidationUnavailable",
            "ProductionAuthState.Error",
        ).forEach { state -> assertTrue(state, productionLogin.contains(state)) }
    }

    @Test
    fun nonAvailableListeningRankUsesBackendAwareCapabilityGateBeforeProviderScreen() {
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val listeningRankRoute = navigation.substringAfter("composable(AppDestination.ListeningRank.route)")
            .substringBefore("composable(AppDestination.PrivateMusicCloud.route)")

        assertTrue(listeningRankRoute.contains("myCapabilityAccess(MyCapability.ListeningRank)"))
        assertTrue(listeningRankRoute.contains("access.loginRequestOrNull()"))
        assertTrue(listeningRankRoute.contains("if (access != MyCapabilityAccess.Available)"))
        assertTrue(listeningRankRoute.contains("ListeningRankScreen("))
        assertTrue(
            listeningRankRoute.indexOf("if (access != MyCapabilityAccess.Available)") <
                listeningRankRoute.indexOf("ListeningRankScreen("),
        )
    }

    @Test
    fun selectedMySessionTruthIsSeparateFromPrivateProviderAdmission() {
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val libraryRoute = navigation.substringAfter("composable(AppDestination.Library.route)")
            .substringBefore("composable(AppDestination.Search.route)")
        val messageCenterRoute = navigation.substringAfter("composable(AppDestination.MessageCenter.route)")
            .substringBefore("composable(AppDestination.MessageDetail.route)")
        val profileRoute = navigation.substringAfter("composable(AppDestination.Profile.route)")
            .substringBefore("composable(AppDestination.ListeningRank.route)")

        assertTrue(navigation.contains("val selectedAccountSessionState = accountSessionState"))
        assertTrue(
            navigation.contains(
                "if (standardPrivateAuthoritySelected) accountSessionState else AccountSessionState.LoggedOut",
            ),
        )
        assertTrue(libraryRoute.contains("sessionState = selectedAccountSessionState"))
        assertTrue(profileRoute.contains("sessionState = selectedAccountSessionState"))
        assertTrue(messageCenterRoute.contains("sessionState = privateAccountSessionState"))
    }

    @Test
    fun authenticatedLitePrivateActionsExplainUnsupportedCapabilityInsteadOfRequestingLogin() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")

        assertTrue(
            app.contains(
                "resolveMyCapability(selectedBackend, authState, MyCapability.Favorites)",
            ),
        )
        assertTrue(
            app.contains(
                "resolveMyCapability(selectedBackend, authState, MyCapability.SyncedPlaylists)",
            ),
        )
        assertTrue(app.contains("unsupportedReason = \"当前音乐服务暂不支持账号收藏\""))
        assertTrue(app.contains("unsupportedReason = \"当前音乐服务暂不支持账号歌单写入\""))
        assertTrue(app.contains("is MyCapabilityAccess.LoginRequired -> loginReason"))
        assertTrue(app.contains("MyCapabilityAccess.NotSupported -> unsupportedReason"))
    }

    @Test
    fun postLoginRestorationRunsOnlyFromActualProductionLoggedInState() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val loginTransition = app.substringAfter("LaunchedEffect(authState, currentRoute)")
            .substringBefore("LaunchedEffect(currentRoute)")

        assertTrue(loginTransition.contains("authState is ProductionAuthState.LoggedIn"))
        assertTrue(loginTransition.contains("becameAuthenticated = isAuthenticated && !wasAuthenticated"))
        assertTrue(loginTransition.contains("if (becameAuthenticated && currentRoute == AppDestination.Login.route)"))
        assertTrue(loginTransition.contains("accountSessionController.completeLogin()"))
        assertTrue(loginTransition.contains("navController.restoreAfterLogin(completedRequest)"))
        assertFalse(loginTransition.contains("credentialStore"))
        assertFalse(loginTransition.contains("qrStatus"))
    }

    @Test
    fun authenticatedAccountPresentationDoesNotPromoteFakeProfileOrVipTruth() {
        val settings = source("java/com/wenking/samoyedmusic/feature/settings/SettingsDetailScreens.kt")
        val library = source("java/com/wenking/samoyedmusic/feature/library/LibraryScreen.kt")
        val profileModels = source("java/com/wenking/samoyedmusic/feature/profile/ProfileModels.kt")
        val profile = source("java/com/wenking/samoyedmusic/feature/profile/ProfileScreen.kt")

        assertFalse(settings.contains("138****0000"))
        assertFalse(settings.contains("概念版用户"))
        assertFalse(library.contains("identity = FakeMyData.identity"))
        val verifiedProfileProjection = profileModels.substringAfter("fun profileIdentityProjection")
            .substringBefore("fun profileListeningRankDestination")
        assertFalse(verifiedProfileProjection.contains("FakeMyData.identity"))
        assertFalse(profile.contains("Stage1ProfileData.identity"))
        assertTrue(settings.contains("会员状态尚未接入"))
        assertTrue(library.contains("会员状态未接入"))
        assertTrue(profileModels.contains("会员状态"))
        assertTrue(profileModels.contains("未接入"))
    }

    @Test
    fun videoRootAndNetworkPolicyRemainWhileD1RootAuthorityIsAddedNarrowly() {
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val manifest = source("AndroidManifest.xml")
        val transport = source("java/com/wenking/samoyedmusic/feature/video/VideoTransportPolicy.kt")
        val allProduction = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        assertTrue(navigation.contains("AppDestination.RemoteVideoGraph.route"))
        assertTrue(navigation.contains("VideoPlaybackSessionOwner"))
        assertTrue(app.contains("onPauseCanonicalAudio = playerController::pause"))
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
        assertTrue(transport.contains("fsmvpc.kugou.com"))
        assertTrue(transport.contains("fsmvpc.tx.kugou.com"))
        assertTrue(allProduction.contains("class ProductionDownloadRootViewModel"))
        assertTrue(allProduction.contains("ManagedDownloadCoordinator"))
        assertFalse(allProduction.contains("class SamoyedMusicApplication"))
    }
}
