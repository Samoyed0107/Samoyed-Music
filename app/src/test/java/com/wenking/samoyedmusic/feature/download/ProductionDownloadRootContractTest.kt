package com.wenking.samoyedmusic.feature.download

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionDownloadRootContractTest {
    @Test
    fun mainActivityRetainsExactlyOneProductionDownloadRootBesideAuthAndPlayback() {
        val source = source("com/wenking/samoyedmusic/MainActivity.kt")

        assertEquals(1, source.countOccurrences("ProductionDownloadRootViewModel by viewModels()"))
        assertEquals(1, source.countOccurrences("ProductionAuthRootViewModel by viewModels()"))
        assertEquals(1, source.countOccurrences("PlaybackConnectionViewModel by viewModels()"))
        assertTrue(source.contains("downloadRootViewModel = productionDownloadRootViewModel"))
    }

    @Test
    fun activityForegroundResumeRequestsRetainedDownloadRootReconciliation() {
        val source = source("com/wenking/samoyedmusic/MainActivity.kt")

        assertTrue(source.contains("override fun onResume()"))
        assertTrue(source.contains("productionDownloadRootViewModel.onAppForeground()"))
    }

    @Test
    fun productionReachableSourcesDoNotUseStage1DownloadAuthority() {
        val forbidden = listOf(
            "defaultStage1DownloadLibraryState",
            "Stage1DownloadLibraryState",
            ".completeDownload(",
            ".completeDownloads(",
        )
        val legacyFixture = File("src/main/java/com/wenking/samoyedmusic/feature/localmusic/Stage1DownloadLibraryState.kt")
            .canonicalFile
        val violations = productionKotlinFiles()
            .filterNot { it.canonicalFile == legacyFixture }
            .flatMap { file -> forbidden.filter(file.readText()::contains).map { token -> "${file.path}:$token" } }
            .toList()

        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun rootOwnsOneCoordinatorAndDownloadedVideosRemainUnavailable() {
        val source = source("com/wenking/samoyedmusic/feature/download/ProductionDownloadRootViewModel.kt")

        assertEquals(1, source.countOccurrences("ManagedDownloadCoordinator("))
        assertTrue(source.contains("override val downloadedVideos: List<VideoEntity> = emptyList()"))
        assertFalse(source.contains("PlaybackAccess.Free"))
        assertFalse(source.contains("AuthenticatedRequestContext"))
    }

    @Test
    fun batchConfirmationReportsAdmissionRatherThanInstantCompletion() {
        val source = source("com/wenking/samoyedmusic/feature/localmusic/BatchDownloadConfirmation.kt")

        assertTrue(source.contains("将开始下载"))
        assertTrue(source.contains("正在恢复下载状态"))
        assertFalse(source.contains("completeDownloads"))
        assertFalse(source.contains("已下载 ${'$'}{plan.eligibleMissingCount} 首"))
    }

    @Test
    fun startupRecoveryIsNonActionableUntilDurableRootTruthIsLoaded() {
        val root = source("com/wenking/samoyedmusic/feature/download/ProductionDownloadRootViewModel.kt")
        val actions = source("com/wenking/samoyedmusic/feature/songaction/SongActionModels.kt")

        assertTrue(root.contains("if (!rootState.initialized) return SongDownloadState.Restoring"))
        assertTrue(root.contains("get() = rootState.initialized"))
        assertTrue(actions.contains("data object Restoring : SongDownloadState"))
    }

    @Test
    fun productionLocalProjectionUsesAcceptedManagedDownloadUnion() {
        val nav = source("com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val localScreen = source("com/wenking/samoyedmusic/feature/localmusic/LocalDownloadScreen.kt")

        assertTrue(nav.contains("derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
        assertTrue(localScreen.contains("activeDownloads = downloadLibrary.activeDownloads"))
        assertTrue(localScreen.contains("completedTracks = downloadLibrary.downloadedTracks"))
        assertTrue(localScreen.contains("managedDownloads = downloadSongs.completedTracks"))
        assertFalse(localScreen.contains("managedDownloads = downloadLibrary.activeDownloads"))
    }

    private fun productionKotlinFiles(): Sequence<File> =
        File("src/main/java").walkTopDown().filter { it.isFile && it.extension == "kt" }

    private fun source(relativePath: String): String = File("src/main/java/$relativePath").readText()

    private fun String.countOccurrences(token: String): Int = windowed(token.length).count { it == token }
}
