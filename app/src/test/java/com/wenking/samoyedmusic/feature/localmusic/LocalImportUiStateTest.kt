package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.feature.localmusic.domain.CandidateSelection
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScope
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMembership
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciliationResult
import com.wenking.samoyedmusic.feature.localmusic.domain.reconcileLocalAssets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalImportUiStateTest {
    @Test
    fun scanSummaryUsesMappedDiscoveryEligibleCandidatesAndExplicitSelectionOnly() {
        val eligibleMusic = asset(1L, category = FolderCategory.Music)
        val outOfScopePodcast = asset(2L, category = FolderCategory.Podcasts)
        val tooShort = asset(3L, durationMs = 59_999L)
        val reconciliation = reconcileLocalAssets(
            discoveredAssets = listOf(eligibleMusic, outOfScopePodcast, tooShort),
            importedMemberships = emptyList(),
            folderPolicy = FolderPolicy.Default,
        )
        val owner = LocalImportUiStateOwner(
            LocalImportUiState.Results(
                LocalImportScanSnapshot(FolderPolicy.Default, discoveredAudioCount = 3, reconciliation),
            ),
        )

        assertEquals(LocalImportScanSummary(3, 1, 0), owner.scanSummary())

        owner.toggleCandidate(eligibleMusic.key)

        assertEquals(LocalImportScanSummary(3, 1, 1), owner.scanSummary())
        assertEquals(
            LocalImportScanSummary(3, 2, 0),
            LocalImportScanSnapshot(
                FolderPolicy(setOf(FolderCategory.Music, FolderCategory.Podcasts)),
                discoveredAudioCount = 3,
                reconciliation = reconcileLocalAssets(
                    discoveredAssets = listOf(eligibleMusic, outOfScopePodcast, tooShort),
                    importedMemberships = emptyList(),
                    folderPolicy = FolderPolicy(setOf(FolderCategory.Music, FolderCategory.Podcasts)),
                ),
            ).scanSummary(selectedCount = 0),
        )
    }

    @Test
    fun scanResultsAlwaysBeginWithEmptySelectionAndNeverImportAutomatically() {
        val eligible = asset(1L)
        val reconciliation = reconcileLocalAssets(listOf(eligible), emptyList()).copy(
            candidateSelection = CandidateSelection.empty().select(eligible.key),
        )
        val owner = LocalImportUiStateOwner(LocalImportUiState.Scanning(FolderPolicy.Default))
        var confirmedKeys = emptySet<MediaStoreAssetKey>()

        owner.publishScanResult(snapshot(reconciliation, discoveredCount = 1))

        assertEquals(0, owner.selectedCount)
        assertFalse(owner.canConfirmImport)
        assertTrue(confirmedKeys.isEmpty())

        owner.toggleCandidate(eligible.key)
        assertEquals(1, owner.selectedCount)
        assertTrue(owner.canConfirmImport)
        assertTrue(confirmedKeys.isEmpty())

        assertTrue(owner.requestImportConfirmation())
        assertTrue(confirmedKeys.isEmpty())
        assertTrue(owner.confirmRequestedImport { confirmedKeys = it })
        assertEquals(setOf(eligible.key), confirmedKeys)
        val importing = owner.state as LocalImportUiState.Importing
        assertEquals(setOf(eligible.key), importing.selectedAssetKeys)
        assertFalse(owner.confirmRequestedImport { error("duplicate import submission") })
    }

    @Test
    fun eligibleCandidatesCanBeSelectedButIneligibleAndAlreadyImportedRowsCannot() {
        val eligible = asset(1L, title = "Same title")
        val tooShort = asset(2L, durationMs = 59_999L)
        val unsupported = asset(3L, format = FormatEligibility.Unsupported)
        val unknownFormat = asset(4L, format = FormatEligibility.Unknown)
        val unknownDuration = asset(5L, durationMs = null)
        val alreadyImported = asset(6L, title = "Same title")
        val reconciliation = reconcileLocalAssets(
            discoveredAssets = listOf(
                eligible,
                tooShort,
                unsupported,
                unknownFormat,
                unknownDuration,
                alreadyImported,
            ),
            importedMemberships = listOf(ImportedMembership(alreadyImported.key)),
        )
        val owner = ownerWithResults(reconciliation, discoveredCount = 6)

        listOf(tooShort, unsupported, unknownFormat, unknownDuration, alreadyImported).forEach {
            owner.toggleCandidate(it.key)
        }
        assertEquals(0, owner.selectedCount)

        owner.toggleCandidate(eligible.key)
        assertEquals(setOf(eligible.key), selectedKeys(owner))

        val rows = (owner.state as LocalImportUiState.Results).snapshot
            .candidateGroups()
            .flatMap(LocalImportCandidateGroup::rows)
        assertEquals(2, rows.count { it.title == "Same title" })
        assertTrue(rows.single { it.assetKey == eligible.key }.isSelectable)
        assertFalse(rows.single { it.assetKey == alreadyImported.key }.isSelectable)
        assertEquals("已导入", rows.single { it.assetKey == alreadyImported.key }.status)
        assertEquals("短于 1 分钟", rows.single { it.assetKey == tooShort.key }.status)
        assertEquals("不支持的格式", rows.single { it.assetKey == unsupported.key }.status)
        assertEquals("格式未知", rows.single { it.assetKey == unknownFormat.key }.status)
        assertEquals("时长未知", rows.single { it.assetKey == unknownDuration.key }.status)
    }

    @Test
    fun selectAllIsExplicitAndOnlySelectsCurrentlyEligibleResults() {
        val eligibleMusic = asset(1L)
        val eligibleDownload = asset(2L, category = FolderCategory.Download)
        val disabledScope = asset(3L, category = FolderCategory.Podcasts)
        val reconciliation = reconcileLocalAssets(
            listOf(eligibleMusic, eligibleDownload, disabledScope),
            emptyList(),
        )
        val owner = ownerWithResults(reconciliation, discoveredCount = 3)

        assertTrue(selectedKeys(owner).isEmpty())
        owner.selectAllCurrentResults()

        assertEquals(setOf(eligibleMusic.key, eligibleDownload.key), selectedKeys(owner))
        assertFalse(disabledScope.key in selectedKeys(owner))
    }

    @Test
    fun folderDefaultsAndExplicitScopeChangesMatchAcceptedDomain() {
        val owner = LocalImportUiStateOwner(LocalImportUiState.FolderScope(FolderPolicy.Default))

        assertEquals(
            setOf(FolderCategory.Music, FolderCategory.Download),
            owner.state.folderPolicy.enabledCategories,
        )

        owner.toggleFolder(FolderCategory.Podcasts)
        owner.toggleFolder(FolderCategory.Download)
        assertEquals(
            setOf(FolderCategory.Music, FolderCategory.Podcasts),
            owner.state.folderPolicy.enabledCategories,
        )
    }

    @Test
    fun partialFailureAndImportOutcomesRemainExplicitStates() {
        val reconciliation = reconcileLocalAssets(listOf(asset(1L)), emptyList())
        val owner = LocalImportUiStateOwner(LocalImportUiState.Scanning(FolderPolicy.Default))

        owner.publishScanResult(
            snapshot(reconciliation, discoveredCount = 1),
            partialFailure = "下载目录暂时不可访问",
        )
        assertTrue(owner.state is LocalImportUiState.PartialFailure)

        owner.publishPartialImportFailure(
            importedCount = 1,
            failedCount = 2,
            message = "部分项目已失效。",
        )
        val partialImport = owner.state as LocalImportUiState.PartialImportFailure
        assertEquals(1, partialImport.importedCount)
        assertEquals(2, partialImport.failedCount)

        owner.publishImportSuccess(importedCount = 3)
        assertEquals(3, (owner.state as LocalImportUiState.ImportSuccess).importedCount)
    }

    @Test
    fun terminalImportStatesReopenAsFreshFolderScopeWithEmptySelection() {
        val customPolicy = FolderPolicy(
            setOf(FolderCategory.Music, FolderCategory.Podcasts),
        )
        val selected = asset(10L)
        val selectedResults = reconcileLocalAssets(listOf(selected), emptyList()).copy(
            candidateSelection = CandidateSelection.empty().select(selected.key),
        )
        val owner = LocalImportUiStateOwner(
            LocalImportUiState.Results(LocalImportScanSnapshot(customPolicy, 1, selectedResults)),
        )

        assertTrue(owner.requestImportConfirmation())
        assertTrue(owner.confirmRequestedImport { })
        owner.publishImportSuccess(importedCount = 2)

        owner.close()
        owner.open()

        val afterSuccess = owner.state as LocalImportUiState.FolderScope
        assertEquals(customPolicy, afterSuccess.folderPolicy)
        assertEquals(0, owner.selectedCount)
        assertFalse(owner.canConfirmImport)

        owner.publishPartialImportFailure(
            importedCount = 1,
            failedCount = 1,
            message = "部分项目已失效。",
        )
        owner.close()
        owner.open()

        val afterPartialFailure = owner.state as LocalImportUiState.FolderScope
        assertEquals(customPolicy, afterPartialFailure.folderPolicy)
        assertEquals(0, owner.selectedCount)
        assertFalse(owner.canConfirmImport)
    }

    @Test
    fun importStorageFailureIsAnExplicitAtomicPersistenceTerminalState() {
        val policy = FolderPolicy(setOf(FolderCategory.Music, FolderCategory.Podcasts))
        val attemptedKey = MediaStoreAssetKey("external_primary", 42L)
        val owner = LocalImportUiStateOwner(
            LocalImportUiState.Importing(policy, setOf(attemptedKey)),
        )

        assertTrue(owner.publishImportStorageFailure())

        val state: LocalImportUiState = owner.state
        assertTrue(state is LocalImportUiState.ImportStorageFailure)
        assertFalse(state is LocalImportUiState.Failure)
        assertFalse(state is LocalImportUiState.PartialImportFailure)
        assertFalse(state is LocalImportUiState.ImportSuccess)
        assertEquals(policy, state.folderPolicy)

        val presentation = requireNotNull(state.outcomePresentationOrNull())
        assertEquals("导入失败", presentation.title)
        assertEquals("未能保存所选歌曲，本次导入未提交。", presentation.message)
        assertEquals("完成", presentation.actionLabel)
        assertFalse(presentation.title.contains("扫描"))
        assertFalse(presentation.title.contains("部分"))
        assertFalse(presentation.message.contains("已导入"))
        assertFalse(presentation.message.contains("失败 1 首"))
    }

    @Test
    fun importStorageFailureCloseAndOpenStartsFreshScopeWithKnownPolicy() {
        val policy = FolderPolicy(setOf(FolderCategory.Music, FolderCategory.Audiobooks))
        val attemptedKey = MediaStoreAssetKey("external_primary", 43L)
        val owner = LocalImportUiStateOwner(
            LocalImportUiState.Importing(policy, setOf(attemptedKey)),
        )
        owner.publishImportStorageFailure()

        owner.close()
        owner.open()

        val reopened = owner.state as LocalImportUiState.FolderScope
        assertEquals(policy, reopened.folderPolicy)
        assertEquals(0, owner.selectedCount)
        assertFalse(owner.canConfirmImport)
    }

    @Test
    fun scanAndPartialImportFailurePresentationsRemainSemanticallyDistinct() {
        val scanOwner = LocalImportUiStateOwner(
            LocalImportUiState.Scanning(FolderPolicy.Default),
        )
        assertFalse(scanOwner.publishImportStorageFailure())
        assertTrue(scanOwner.state is LocalImportUiState.Scanning)

        val scanFailure = LocalImportUiState.Failure(
            FolderPolicy.Default,
            "无法读取所选范围",
        ).outcomePresentationOrNull()
        val partialImport = LocalImportUiState.PartialImportFailure(
            folderPolicy = FolderPolicy.Default,
            importedCount = 2,
            failedCount = 1,
            message = "部分项目已失效。",
        ).outcomePresentationOrNull()

        assertEquals("扫描失败", scanFailure?.title)
        assertEquals("调整范围后重试", scanFailure?.actionLabel)
        assertEquals("无法读取所选范围", scanFailure?.message)
        assertEquals("部分歌曲导入失败", partialImport?.title)
        assertEquals("已导入 2 首，失败 1 首。部分项目已失效。", partialImport?.message)
        assertFalse(partialImport?.message == "未能保存所选歌曲，本次导入未提交。")
    }

    @Test
    fun importUiSourceDoesNotKnowPersistenceOrMediaStoreImplementations() {
        val uiSource = listOf(
            "LocalImportUiState.kt",
            "LocalImportSurface.kt",
            "LocalDownloadScreen.kt",
        ).joinToString(separator = "\n") { name ->
            File("src/main/java/com/wenking/samoyedmusic/feature/localmusic/$name").readText()
        }

        listOf(
            "import android.util.AtomicFile",
            "import com.google.gson",
            "import android.content.ContentResolver",
            "import android.provider.MediaStore",
            "import com.wenking.samoyedmusic.feature.localmusic.data.persistence",
        ).forEach { forbidden ->
            assertFalse(uiSource.contains(forbidden))
        }
    }

    @Test
    fun partialScanFailureRemainsVisibleForZeroFilteredAndEligibleSuccessfulResults() {
        val owner = LocalImportUiStateOwner(LocalImportUiState.Scanning(FolderPolicy.Default))

        owner.publishScanResult(
            snapshot(ReconciliationResult(emptyList(), emptyList()), discoveredCount = 0),
            partialFailure = "部分目录不可访问",
        )
        val zeroDiscovery = owner.state as LocalImportUiState.PartialFailure
        assertEquals(0, zeroDiscovery.snapshot.discoveredAudioCount)
        assertTrue(zeroDiscovery.snapshot.reconciliation.candidates.isEmpty())

        val filtered = reconcileLocalAssets(
            discoveredAssets = listOf(asset(1L, durationMs = 30_000L)),
            importedMemberships = emptyList(),
        )
        owner.publishScanResult(
            snapshot(filtered, discoveredCount = 1),
            partialFailure = "部分目录不可访问",
        )
        val allFiltered = owner.state as LocalImportUiState.PartialFailure
        assertEquals(1, allFiltered.snapshot.reconciliation.candidates.size)
        assertTrue(allFiltered.snapshot.reconciliation.eligibleCandidates.isEmpty())

        val eligible = reconcileLocalAssets(listOf(asset(2L)), emptyList())
        owner.publishScanResult(
            snapshot(eligible, discoveredCount = 1),
            partialFailure = "部分目录不可访问",
        )
        val withEligible = owner.state as LocalImportUiState.PartialFailure
        assertEquals(setOf(MediaStoreAssetKey("external_primary", 2L)), withEligible.snapshot.reconciliation.eligibleCandidates.mapTo(linkedSetOf()) { it.key })
        assertEquals(0, owner.selectedCount)
    }

    @Test
    fun noDiscoveredAudioAndAllFilteredAreDifferentTruthfulStates() {
        val owner = LocalImportUiStateOwner(LocalImportUiState.Scanning(FolderPolicy.Default))

        owner.publishScanResult(snapshot(ReconciliationResult(emptyList(), emptyList()), 0))
        assertTrue(owner.state is LocalImportUiState.NoDiscoveredAudio)

        val allFiltered = reconcileLocalAssets(
            discoveredAssets = listOf(
                asset(1L, durationMs = 59_999L),
                asset(2L, format = FormatEligibility.Unsupported),
            ),
            importedMemberships = emptyList(),
        )
        owner.publishScanResult(snapshot(allFiltered, 2))
        assertTrue(owner.state is LocalImportUiState.AllDiscoveredFiltered)
        assertFalse(owner.canConfirmImport)
    }

    @Test
    fun durationExplanationIsMandatoryAndProductSourceHasNoRecoveryWording() {
        assertEquals(
            "时长短于 1 分钟的音频不会显示在可导入歌曲中。",
            LOCAL_IMPORT_DURATION_EXPLANATION,
        )
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/localmusic")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }

        listOf("RestoreSongs", "恢复歌曲", "已恢复").forEach { forbidden ->
            assertFalse(source.contains(forbidden))
        }

        val importSurface = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalImportSurface.kt",
        ).readText()
        val localVisuals = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalDownloadVisuals.kt",
        ).readText()
        assertTrue(importSurface.contains("LOCAL_IMPORT_DURATION_EXPLANATION"))
        assertTrue(localVisuals.contains("LOCAL_IMPORT_DURATION_EXPLANATION"))
    }

    @Test
    fun productionLocalScreenDoesNotUseHistoricalFakeScanCompletionAsTruth() {
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalDownloadScreen.kt",
        ).readText()

        assertFalse(source.contains("delay(900"))
        assertFalse(source.contains("externalLibrary.startScan()"))
        assertFalse(source.contains("externalLibrary.completeScan()"))
        assertTrue(source.contains("localImportOwner.open()"))
    }

    @Test
    fun permissionAndScanFailureStatesCoverRetryAndSettingsRoutes() {
        val owner = LocalImportUiStateOwner()
        assertTrue(owner.state is LocalImportUiState.PermissionNotRequested)

        owner.onPermissionDenied(permanently = false)
        assertEquals(
            LocalImportPermissionDenial.Temporary,
            (owner.state as LocalImportUiState.PermissionDenied).denial,
        )
        owner.onPermissionDenied(permanently = true)
        assertEquals(
            LocalImportPermissionDenial.Permanent,
            (owner.state as LocalImportUiState.PermissionDenied).denial,
        )

        owner.onPermissionGranted()
        assertTrue(owner.state is LocalImportUiState.FolderScope)
        assertEquals(FolderPolicy.Default, owner.startScan())
        assertTrue(owner.state is LocalImportUiState.Scanning)
        owner.publishScanFailure("无法读取所选范围")
        assertTrue(owner.state is LocalImportUiState.Failure)
    }

    private fun ownerWithResults(
        reconciliation: ReconciliationResult,
        discoveredCount: Int,
    ): LocalImportUiStateOwner = LocalImportUiStateOwner(
        LocalImportUiState.Results(snapshot(reconciliation, discoveredCount)),
    )

    private fun selectedKeys(owner: LocalImportUiStateOwner): Set<MediaStoreAssetKey> =
        (owner.state as LocalImportUiState.SelectableResults)
            .snapshot
            .reconciliation
            .candidateSelection
            .selectedAssetKeys

    private fun snapshot(
        reconciliation: ReconciliationResult,
        discoveredCount: Int,
    ) = LocalImportScanSnapshot(FolderPolicy.Default, discoveredCount, reconciliation)

    private fun asset(
        id: Long,
        title: String = "Song $id",
        durationMs: Long? = 120_000L,
        category: FolderCategory = FolderCategory.Music,
        format: FormatEligibility = FormatEligibility.Supported,
    ) = DiscoveredAsset(
        key = MediaStoreAssetKey("external_primary", id),
        contentUri = ContentUri("content://media/external_primary/audio/media/$id"),
        durationMs = durationMs,
        folderScope = FolderScope(category, "${category.name}/Album/"),
        formatEligibility = format,
        declaredFormat = "audio/mpeg",
        title = title,
        artist = "Artist",
        album = "Album",
        fileName = "song-$id.mp3",
    )
}
