package com.wenking.samoyedmusic.feature.cloud

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudArchitectureContractTest {
    private val productionSources by lazy {
        File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.invariantSeparatorsPath to it.readText() }
    }

    @Test
    fun cloudHasOnePresentationOwnerAndConsumesExistingRootOwnersThroughCallbacks() {
        val all = productionSources.values.joinToString("\n")
        val nav = source("KcpNavHost.kt")
        val screens = source("CloudScreens.kt")

        assertEquals(1, Regex("class Stage1CloudLibraryState\\(").findAll(all).count())
        assertEquals(1, Regex("remember \\{ defaultStage1CloudLibraryState\\(localTracks\\) }").findAll(nav).count())
        assertTrue(nav.contains("val localTracks = externalLocalLibrary.externalTracks"))
        assertFalse(nav.contains("derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
        assertFalse(source("CloudModels.kt").contains("LocalImportRepository"))
        assertFalse(source("CloudModels.kt").contains("LocalLibraryProjectionOwner"))
        assertFalse(screens.contains("LocalImportRepository"))
        assertFalse(screens.contains("LocalLibraryProjectionOwner"))
        assertTrue(nav.contains("onPlayQueue = onCloudPlayQueue"))
        assertTrue(nav.contains("onQueueNext = onCloudQueueNext"))
        assertTrue(nav.contains("onAddToPlaylist = onAddToPlaylist"))
        assertTrue(nav.contains("onSongActionRequest = resolvedSongActionRequest"))
        assertTrue(screens.contains("LibraryToolbarAction(\"多选\""))
        assertTrue(screens.contains("CollectionSelectionPolicies.cloud"))
        assertFalse(screens.contains("FakePlayerController"))
        assertFalse(source("CloudModels.kt").contains("Stage1DownloadLibraryState"))
        assertFalse(source("CloudModels.kt").contains("Stage1ExternalLocalLibraryState"))
    }

    @Test
    fun routesAreDedicatedAndUploadButtonsShareOnePickerImplementation() {
        val nav = source("KcpNavHost.kt")
        val destinations = source("AppDestination.kt")

        assertTrue(destinations.contains("my/cloud/search"))
        assertTrue(destinations.contains("my/cloud/upload"))
        assertEquals(2, Regex("cloudLibrary.openUploadPicker\\(localTracks, preselectAllEligible = ").findAll(nav).count())
        assertTrue(nav.contains("preselectAllEligible = false"))
        assertTrue(nav.contains("preselectAllEligible = true"))
        assertEquals(1, Regex("CloudUploadPickerScreen\\(").findAll(nav).count())
    }

    @Test
    fun productionCloudUiUsesProductDisclosureAndNoDeveloperFakeOrBackendClaims() {
        val screens = source("CloudScreens.kt")
        val models = source("CloudModels.kt")

        assertTrue(screens.contains("演示数据"))
        assertTrue(screens.contains("cloudDemoDisclosure"))
        assertTrue(screens.contains("本次新增"))
        assertTrue(screens.contains("云盘当前共"))
        assertTrue(models.contains("演示模式"))
        assertFalse(screens.contains("Fake"))
        assertFalse(screens.contains("Mock"))
        assertFalse(models.contains("endpoint"))
        assertFalse(models.contains("remoteFileId"))
        assertFalse(models.contains("networkRequest"))
        assertFalse(models.contains("distinctBy { it.title"))
        assertFalse(models.contains("distinctBy { it.artist"))
    }

    @Test
    fun accountLoadingEmptyErrorAndLoggedOutAreSeparateUiBranches() {
        val screens = source("CloudScreens.kt")

        assertTrue(screens.contains("AccountSessionState.LoggedOut"))
        assertTrue(screens.contains("CloudContentPresentation.Loading"))
        assertTrue(screens.contains("CloudContentPresentation.Empty"))
        assertTrue(screens.contains("CloudContentPresentation.Error"))
        assertTrue(screens.contains("CloudLoggedOutGate"))
        assertTrue(screens.contains("AccountCapabilityGate"))
    }

    private fun source(fileName: String): String = productionSources
        .filterKeys { it.endsWith(fileName) }
        .values
        .single()
}
