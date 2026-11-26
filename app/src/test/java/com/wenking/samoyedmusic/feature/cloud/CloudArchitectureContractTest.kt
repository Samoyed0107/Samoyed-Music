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
    fun cloudReadUsesProductionOwnerAndNoStage1OrLocalMembershipAuthority() {
        val all = productionSources.values.joinToString("\n")
        val nav = source("KcpNavHost.kt")
        val app = source("SamoyedMusicApp.kt")
        val screens = source("CloudScreens.kt")

        assertTrue(all.contains("class CloudReadStateOwner("))
        assertTrue(app.contains("CloudReadStateOwner.productionFactory"))
        assertTrue(app.contains("authRootViewModel.authenticatedRequestContext"))
        assertTrue(app.contains("cloudReadStateOwner.refreshAuthBinding()"))
        assertTrue(app.contains("cloudReadStateOwner.refresh()"))
        assertTrue(nav.contains("cloudReadState: CloudReadState"))
        assertFalse(nav.contains("defaultStage1CloudLibraryState(localTracks)"))
        assertFalse(nav.contains("Stage1CloudDemoData"))
        assertTrue(nav.contains("val localTracks = derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
        assertFalse(screens.contains("state: Stage1CloudLibraryState"))
        assertTrue(screens.contains("state: CloudReadState"))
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
    fun uploadPickerAndManagerUseRealUploadOwnerWithoutFabricatedReadMembership() {
        val nav = source("KcpNavHost.kt")
        val destinations = source("AppDestination.kt")
        val screens = source("CloudScreens.kt")

        assertTrue(destinations.contains("my/cloud/search"))
        assertTrue(destinations.contains("my/cloud/upload"))
        assertTrue(destinations.contains("my/cloud/uploads"))
        assertEquals(1, Regex("CloudUploadPickerScreen\\(").findAll(nav).count())
        assertEquals(1, Regex("cloudUploadPickerState\\.openProductionUploadPicker\\(").findAll(nav).count())
        assertFalse(nav.contains("cloudReadState.openUploadPicker"))
        assertFalse(screens.contains("state.confirmUpload()"))
        assertTrue(nav.contains("onSubmit = cloudUploadStateOwner::admit"))
        assertTrue(nav.contains("cloudUploadStateOwner.refreshAuthBinding()"))
        assertTrue(nav.contains("CloudUploadManagerScreen("))
        assertTrue(source("CloudUploadStateOwner.kt").contains("AtomicFile(file)"))
        assertTrue(screens.contains("上传成功 · 已在云盘中确认"))
        assertFalse(screens.contains("上传功能暂不可用"))
    }

    @Test
    fun uploadAuthorityProviderReadsCurrentBackendRuntimeOutsideComposeSnapshot() {
        val app = source("SamoyedMusicApp.kt")
        val nav = source("KcpNavHost.kt")

        assertTrue(app.contains("val cloudUploadCurrentContext = remember(authRootViewModel, backendPreferenceOwner)"))
        assertTrue(app.contains("val backend = backendPreferenceOwner.state.value.backend"))
        assertTrue(app.contains("authRootViewModel.authenticatedRequestContext(backend)"))
        assertTrue(app.contains("cloudUploadCurrentContext = cloudUploadCurrentContext"))
        assertTrue(nav.contains("cloudUploadCurrentContext: () -> AuthenticatedRequestContext?"))
        assertTrue(nav.contains("CloudUploadStateOwner.productionFactory(context.applicationContext, cloudUploadCurrentContext)"))
        assertFalse(nav.contains("rememberUpdatedState(selectedAuthContext?.takeIf { cloudWriteAuthorityAvailable })"))
    }

    @Test
    fun uploadRetryReusesOneLogicalRowAndTracksFailureAttemptsSeparately() {
        val owner = source("CloudUploadStateOwner.kt")
        val screens = source("CloudScreens.kt")

        assertTrue(owner.contains("val failureCount: Int = 0"))
        assertFalse(owner.contains("taskId = UUID.randomUUID().toString(),\n            admittedGeneration = context.sessionGeneration.value,\n            phase = CloudUploadPhase.Preparing"))
        assertTrue(owner.contains("current.map { task -> if (task.taskId == old.taskId) replacement else task }"))
        assertFalse(screens.contains("tasks.sumOf(CloudUploadTask::failureCount)"))
        assertTrue(screens.contains("CloudUploadPhase.Ambiguous"))
        assertTrue(screens.contains("待确认 \$confirming"))
        assertTrue(screens.contains("CloudUploadPhase.Failed"))
    }

    @Test
    fun uploadManagerHidesSucceededRowsButKeepsUnderlyingTaskState() {
        val screens = source("CloudScreens.kt")
        val manager = screens.substringAfter("fun CloudUploadManagerScreen(")
            .substringBefore("private fun CloudUploadStatusSurface(")

        assertTrue(manager.contains("val visibleTasks = tasks.filterNot"))
        assertTrue(manager.contains("CloudUploadPhase.Succeeded"))
        assertTrue(manager.contains("if (visibleTasks.isEmpty())"))
        assertTrue(manager.contains("items(visibleTasks, key = CloudUploadTask::taskId)"))
    }

    @Test
    fun failedUploadOffersDismissAlongsideRetry_andSuccessRefreshesCloudRead() {
        val owner = source("CloudUploadStateOwner.kt")
        val screens = source("CloudScreens.kt")
        val nav = source("KcpNavHost.kt")

        assertTrue(owner.contains("fun dismiss(taskId: String)"))
        assertTrue(owner.contains("CloudUploadPhase.Ambiguous"))
        assertTrue(screens.contains("Text(\"取消\")"))
        assertTrue(screens.contains("Text(\"移除任务\")"))
        assertTrue(screens.contains("Text(\"重新检查\")"))
        assertTrue(nav.contains("onDismiss = cloudUploadStateOwner::dismiss"))
        assertTrue(nav.contains("onCloudRefresh()"))
    }

    @Test
    fun cloudMainUsesOneVerticalLazyListAndFrozenScrollContract() {
        val screens = source("CloudScreens.kt")
        val main = screens.substringAfter("fun PrivateMusicCloudScreen(")
            .substringBefore("fun CloudSearchScreen(")

        assertEquals(1, Regex("\\bLazyColumn\\(").findAll(main).count())
        assertFalse(main.contains("CloudBackupRelationshipCard"))
        assertFalse(main.contains("本地可备份"))
        assertFalse(main.contains("CloudReadContent("))
        assertTrue(main.contains("CloudHeader("))
        assertTrue(main.contains("CloudCapacityCard(capacityState, onRetry)"))
        assertTrue(main.contains("stickyHeader(\"cloud-toolbar\")"))
        assertTrue(main.contains("CloudSongTableHeader()"))
        assertTrue(main.contains("LibrarySelectionActionBar("))
        assertTrue(main.contains("LibraryToolbarAction(\"上传\", LibraryIconGraphic.Upload, onClick = onUpload, showLabel = !isPhone)"))
    }

    @Test
    fun productionCloudUiRemovesDemoCapacityAndUsesProviderMembershipTruth() {
        val screens = source("CloudScreens.kt")
        val models = source("CloudModels.kt")

        assertTrue(screens.contains("CloudCapacityCard"))
        assertTrue(screens.contains("capacityState: CloudCapacityState"))
        assertFalse(screens.contains("state.capacity"))
        assertFalse(screens.contains("60 GB"))
        assertTrue(screens.contains("容量信息暂不可用"))
        assertTrue(screens.contains("item.membershipId"))
        assertTrue(screens.contains("item.canonicalSong"))
        assertTrue(screens.contains("cloudMetadataPresentation(item)"))
        assertTrue(screens.contains("val displayName = metadataPresentation.title"))
        assertFalse(screens.contains("Fake"))
        assertFalse(screens.contains("Mock"))
        assertFalse(models.contains("endpoint"))
        assertFalse(models.contains("remoteFileId"))
        assertFalse(models.contains("networkRequest"))
        assertFalse(models.contains("distinctBy { it.title"))
        assertFalse(models.contains("distinctBy { it.artist"))
    }

    @Test
    fun cloudReadStateVariantsRemainSeparateAndRefreshUsesOwnerCallback() {
        val screens = source("CloudScreens.kt")

        assertTrue(screens.contains("CloudReadState.LoginRequired"))
        assertTrue(screens.contains("CloudReadState.Loading"))
        assertTrue(screens.contains("is CloudReadState.Content"))
        assertTrue(screens.contains("is CloudReadState.Empty"))
        assertTrue(screens.contains("is CloudReadState.Error"))
        assertTrue(screens.contains("is CloudReadState.RiskVerificationRequired"))
        assertTrue(screens.contains("is CloudReadState.ReAuthRequired"))
        assertTrue(screens.contains("CloudLoggedOutGate"))
        assertTrue(screens.contains("AccountCapabilityGate"))
        assertTrue(screens.contains("onRetry"))
    }

    private fun source(fileName: String): String = productionSources
        .filterKeys { it.endsWith(fileName) }
        .values
        .single()
}
