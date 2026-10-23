package com.wenking.samoyedmusic.feature.account.auth

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthenticatedMediaRuntimeContractTest {
    @Test
    fun productionAuthRuntimeExistsAsProcessScopedMediaAuthority() {
        val runtime = File(
            "src/main/java/com/wenking/samoyedmusic/feature/account/auth/ProductionAuthRuntime.kt",
        )

        assertTrue(
            "Authenticated media requires a process/application-scoped ProductionAuthRuntime.",
            runtime.exists(),
        )
    }

    @Test
    fun activityAuthRootDelegatesToProcessRuntimeInsteadOfOwningCredentialsOrController() {
        val source = productionSource("feature/account/auth/ProductionAuthRootViewModel.kt")

        assertTrue(source.contains("ProductionAuthRuntime.production(application)"))
        assertFalse(source.contains("KeystoreAccountCredentialStore("))
        assertFalse(source.contains("ProductionAuthController("))
        assertFalse(source.contains("KugouAuthProviderGateway("))
    }

    @Test
    fun playbackAndDownloadAcquireSameApplicationScopedRuntimeWithoutRawCredentials() {
        val playback = productionSource("playback/PlaybackService.kt")
        val download = productionSource("feature/download/ProductionDownloadRootViewModel.kt")

        assertTrue(playback.contains("ProductionAuthRuntimes.production(application)"))
        assertTrue(playback.contains("playbackAuthRuntimes?.standard"))
        assertTrue(playback.contains("requireNotNull(playbackAuthRuntimes).lite"))
        assertTrue(download.contains("ProductionAuthRuntime.production(application)"))
        assertFalse(playback.contains("AccountCredentialEnvelope"))
        assertFalse(download.contains("AccountCredentialEnvelope"))
        assertFalse(playback.contains("KeystoreAccountCredentialStore"))
        assertFalse(download.contains("KeystoreAccountCredentialStore"))
    }

    @Test
    fun runtimeAndMediaOwnersDoNotLogCredentialMaterial() {
        val sources = listOf(
            "feature/account/auth/ProductionAuthRuntime.kt",
            "playback/PlaybackService.kt",
            "feature/download/ProductionDownloadRootViewModel.kt",
        ).map(::productionSource)

        sources.forEach { source ->
            assertFalse(source.contains("Log."))
            assertFalse(source.contains("println("))
            assertFalse(source.contains("credential.token"))
        }
    }

    private fun productionSource(relativePath: String): String =
        File("src/main/java/com/wenking/samoyedmusic/$relativePath").readText()
}
