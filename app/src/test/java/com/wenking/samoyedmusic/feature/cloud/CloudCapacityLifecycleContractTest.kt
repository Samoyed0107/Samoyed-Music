package com.wenking.samoyedmusic.feature.cloud

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCapacityLifecycleContractTest {
    private val productionSources by lazy {
        File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.invariantSeparatorsPath to it.readText() }
    }

    @Test
    fun rootOwnsIndependentCapacityStateAndManualRefreshDoesNotGateCloudRead() {
        val app = source("SamoyedMusicApp.kt")
        val owner = source("CloudCapacityStateOwner.kt")
        val readOwner = source("CloudReadStateOwner.kt")

        assertTrue(app.contains("CloudCapacityStateOwner.productionFactory"))
        assertTrue(app.contains("cloudCapacityStateOwner.refreshAuthBinding()"))
        assertTrue(app.contains("cloudCapacityState = cloudCapacityStateOwner.state"))
        assertTrue(app.contains("onCloudCapacityRefreshIfStale = cloudCapacityStateOwner::refreshIfStale"))
        assertTrue(app.contains("cloudReadStateOwner.refresh()"))
        assertTrue(app.contains("cloudCapacityStateOwner.refresh()"))
        assertFalse(readOwner.contains("CloudCapacity"))
        assertFalse(owner.contains("CloudReadResult.Failure"))
    }

    @Test
    fun authoritativeUploadAndDeleteSuccessRefreshCapacityWhileAmbiguousDoesNot() {
        val app = source("SamoyedMusicApp.kt")
        val nav = source("KcpNavHost.kt")

        val deleteEffect = app.substringAfter("LaunchedEffect(cloudWriteStateOwner.state, cloudDeleteAuthBinding)")
            .substringBefore("var wasAuthenticated")
        assertTrue(deleteEffect.contains("refreshCloudReadIfCurrent"))
        assertTrue(deleteEffect.contains("cloudCapacityStateOwner.refreshAfterConfirmedMutation()"))

        val uploadRefresh = nav.substringAfter("val confirmedUploadTaskIds")
            .substringBefore("val capacityForegroundRefresh")
        assertTrue(uploadRefresh.contains("CloudUploadPhase.Succeeded"))
        assertTrue(uploadRefresh.contains("onCloudCapacityMutationRefresh()"))
        assertFalse(uploadRefresh.contains("CloudUploadPhase.Ambiguous"))
        assertFalse(uploadRefresh.contains("bytesUploaded"))
    }

    @Test
    fun foregroundUsesControlledTtlAndAuthorityTransitionsRejectLateResponses() {
        val nav = source("KcpNavHost.kt")
        val owner = source("CloudCapacityStateOwner.kt")

        assertTrue(nav.contains("Lifecycle.Event.ON_START"))
        assertTrue(nav.contains("onCloudCapacityRefreshIfStale()"))
        assertTrue(owner.contains("CAPACITY_FRESHNESS_TTL_MS = 60_000L"))
        assertTrue(owner.contains("requestGeneration == localGeneration"))
        assertTrue(owner.contains("current.accountIdentity == identity"))
        assertTrue(owner.contains("current.sessionGeneration == session"))
        assertTrue(owner.contains("activeJob?.cancel()"))
        assertFalse(owner.contains("delay("))
        assertFalse(owner.contains("while (true)"))
    }

    private fun source(fileName: String): String = productionSources
        .filterKeys { it.endsWith(fileName) }
        .values
        .single()
}
