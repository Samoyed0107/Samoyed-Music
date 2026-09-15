package com.wenking.samoyedmusic.feature.localmusic.data.persistence

import android.content.Context
import com.wenking.samoyedmusic.feature.localmusic.domain.CandidateSelection
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScope
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScopeOverride
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMembership
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.StoredAssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import com.wenking.samoyedmusic.feature.localmusic.domain.reconcileLocalAssets
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LocalImportPersistenceTest {
    private lateinit var context: Context
    private lateinit var stateDirectory: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        stateDirectory = File(context.filesDir, "local_import")
        stateDirectory.deleteRecursively()
    }

    @After
    fun tearDown() {
        stateDirectory.deleteRecursively()
    }

    @Test
    fun v1JsonRoundTrip_preservesCompositeIdentityNullableMetadataCodesAndFalseOverride() {
        val file = MemoryStateFile()
        val repository = AtomicFileLocalImportRepository(file)
        val asset = asset(
            volume = "0123-4567",
            id = 7L,
            title = null,
            artist = null,
            relativePath = "Music/Artist/",
        )

        repository.confirmImports(listOf(asset), importedAtEpochMillis = 10L, reconciledAtEpochMillis = 11L)
        repository.putFolderOverride(
            FolderScopeOverride(
                volumeName = "0123-4567",
                normalizedRelativePath = "Music/Artist/",
                enabled = false,
                policyVersion = 4,
            ),
        )

        val payload = requireNotNull(file.committed)
        val reopened = AtomicFileLocalImportRepository(file).loadState()
        val record = reopened.importedAssets.getValue(MediaStoreAssetKey("0123-4567", 7L))
        val override = reopened.folderOverrides.getValue("0123-4567" to "Music/Artist/")

        assertTrue(payload.contains("\"schemaVersion\":1"))
        assertTrue(payload.contains("\"lastKnownAvailability\":\"AVAILABLE\""))
        assertTrue(payload.contains("\"enabled\":false"))
        assertTrue(payload.contains("\"policyVersion\":4"))
        assertFalse(payload.contains("CandidateSelection"))
        assertFalse(payload.contains("selectedAssetKeys"))
        assertNull(record.metadata.title)
        assertNull(record.metadata.artist)
        assertEquals("Music/Artist/", record.metadata.normalizedRelativePath)
        assertEquals(StoredAssetAvailability.Available, record.lastKnownAvailability)
        assertFalse(override.enabled)
        assertEquals(4, override.policyVersion)
    }

    @Test
    fun sameNumericIdOnDifferentVolumes_remainsTwoImportedRecords() {
        val repository = AtomicFileLocalImportRepository(MemoryStateFile())
        repository.confirmImports(
            listOf(asset("external_primary", 9L), asset("0123-4567", 9L)),
            importedAtEpochMillis = 100L,
        )

        assertEquals(2, repository.listImported().size)
        assertTrue(repository.getImported(MediaStoreAssetKey("external_primary", 9L)) != null)
        assertTrue(repository.getImported(MediaStoreAssetKey("0123-4567", 9L)) != null)
    }

    @Test
    fun realAtomicFile_successfullyReopensCommittedState() {
        val first = AtomicFileLocalImportRepository(context)
        first.confirmImports(listOf(asset(id = 1L)), importedAtEpochMillis = 1L)

        val reopened = AtomicFileLocalImportRepository(context)
        assertTrue(reopened.getImported(MediaStoreAssetKey("external_primary", 1L)) != null)
    }

    @Test
    fun storeReplacement_reopensLatestCommittedPayload() {
        val file = MemoryStateFile()
        val repository = AtomicFileLocalImportRepository(file)
        repository.confirmImports(listOf(asset(id = 1L)), importedAtEpochMillis = 1L)
        repository.removeImport(MediaStoreAssetKey("external_primary", 1L))
        repository.confirmImports(listOf(asset(id = 2L)), importedAtEpochMillis = 2L)

        val reopened = AtomicFileLocalImportRepository(file)
        assertNull(reopened.getImported(MediaStoreAssetKey("external_primary", 1L)))
        assertTrue(reopened.getImported(MediaStoreAssetKey("external_primary", 2L)) != null)
    }

    @Test
    fun writeFailure_preservesPriorCommittedState() {
        val file = MemoryStateFile()
        val repository = AtomicFileLocalImportRepository(file)
        repository.confirmImports(listOf(asset(id = 1L)), importedAtEpochMillis = 1L)
        val committedBeforeFailure = file.committed
        file.failWrites = true

        assertThrows(IOException::class.java) {
            repository.confirmImports(listOf(asset(id = 2L)), importedAtEpochMillis = 2L)
        }

        file.failWrites = false
        assertEquals(committedBeforeFailure, file.committed)
        val reopened = AtomicFileLocalImportRepository(file)
        assertTrue(reopened.getImported(MediaStoreAssetKey("external_primary", 1L)) != null)
        assertNull(reopened.getImported(MediaStoreAssetKey("external_primary", 2L)))
    }

    @Test
    fun concurrentMutations_areSerializedWithoutLostUpdates() {
        val file = ObservingStateFile()
        val repository = AtomicFileLocalImportRepository(file)
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val done = CountDownLatch(40)

        repeat(40) { index ->
            executor.execute {
                start.await()
                try {
                    repository.putFolderOverride(
                        FolderScopeOverride("external_primary", "Folder-$index/", index % 2 == 0, 1),
                    )
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        executor.shutdownNow()

        assertEquals(1, file.maxConcurrentWrites.get())
        assertEquals(40, repository.loadState().folderOverrides.size)
    }

    @Test
    fun twoRepositoryHandles_sameBackingState_shareOneReadModifyWriteBoundary() {
        val file = TwoHandleRaceStateFile()
        val first = AtomicFileLocalImportRepository(file)
        val second = AtomicFileLocalImportRepository(file)
        val executor = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)

        executor.execute {
            start.await()
            try {
                first.putFolderOverride(FolderScopeOverride("external_primary", "First/", true, 1))
            } finally {
                done.countDown()
            }
        }
        executor.execute {
            start.await()
            try {
                second.putFolderOverride(FolderScopeOverride("external_primary", "Second/", false, 1))
            } finally {
                done.countDown()
            }
        }

        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        executor.shutdownNow()

        val reopened = AtomicFileLocalImportRepository(file).loadState()
        assertTrue(reopened.folderOverrides.containsKey("external_primary" to "First/"))
        assertTrue(reopened.folderOverrides.containsKey("external_primary" to "Second/"))
        assertEquals(2, reopened.folderOverrides.size)
    }

    @Test
    fun corruptAndNewerSchema_failClosedInsteadOfBecomingEmpty() {
        val corrupt = AtomicFileLocalImportRepository(MemoryStateFile("not-json"))
        assertThrows(LocalImportStorageException::class.java) { corrupt.loadState() }

        val newer = AtomicFileLocalImportRepository(
            MemoryStateFile("""{"schemaVersion":99,"importedAssets":[],"folderOverrides":[]}"""),
        )
        assertThrows(LocalImportStorageException::class.java) { newer.loadState() }
    }

    @Test
    fun schemaZeroMigration_preservesIdentityImportedAtAndExplicitFalseOverride() {
        val legacy = """
            {
              "schemaVersion": 0,
              "importedAssets": [{
                "volumeName": "0123-4567",
                "mediaStoreId": 55,
                "importedAtEpochMillis": 1234,
                "title": "Legacy",
                "artist": null,
                "album": null,
                "fileName": "legacy.mp3",
                "durationMs": 90000,
                "declaredFormat": "mp3",
                "folderCategory": "MUSIC",
                "normalizedRelativePath": "Music/",
                "lastKnownAvailability": "MISSING",
                "lastReconciledAtEpochMillis": 1300
              }],
              "folderOverrides": [{
                "volumeName": "0123-4567",
                "normalizedRelativePath": "Music/",
                "enabled": false,
                "policyVersion": 2
              }]
            }
        """.trimIndent()

        val state = AtomicFileLocalImportRepository(MemoryStateFile(legacy)).loadState()
        val record = state.importedAssets.getValue(MediaStoreAssetKey("0123-4567", 55L))
        val override = state.folderOverrides.getValue("0123-4567" to "Music/")

        assertEquals(1234L, record.importedAtEpochMillis)
        assertEquals(StoredAssetAvailability.Missing, record.lastKnownAvailability)
        assertFalse(override.enabled)
        assertEquals(2, override.policyVersion)
    }

    @Test
    fun reconciliationRetainsMembershipForMissingAndUnavailableAndPreservesImportedAt() {
        val repository = AtomicFileLocalImportRepository(MemoryStateFile())
        val imported = asset(id = 1L, title = "Original")
        repository.confirmImports(listOf(imported), importedAtEpochMillis = 100L, reconciledAtEpochMillis = 101L)

        repository.applyReconciliation(
            reconcileLocalAssets(
                discoveredAssets = emptyList(),
                importedMemberships = listOf(ImportedMembership(imported.key)),
                unavailableVolumes = setOf("external_primary"),
            ),
            reconciledAtEpochMillis = 200L,
        )
        var record = requireNotNull(repository.getImported(imported.key))
        assertEquals(100L, record.importedAtEpochMillis)
        assertEquals(StoredAssetAvailability.VolumeUnavailable, record.lastKnownAvailability)

        repository.applyReconciliation(
            reconcileLocalAssets(
                discoveredAssets = emptyList(),
                importedMemberships = listOf(ImportedMembership(imported.key)),
            ),
            reconciledAtEpochMillis = 300L,
        )
        record = requireNotNull(repository.getImported(imported.key))
        assertEquals(100L, record.importedAtEpochMillis)
        assertEquals(StoredAssetAvailability.Missing, record.lastKnownAvailability)
        assertEquals(300L, record.lastReconciledAtEpochMillis)
    }

    @Test
    fun discoveredMetadataRefresh_preservesImportedAtAndUpdatesSnapshotInOneBatch() {
        val repository = AtomicFileLocalImportRepository(MemoryStateFile())
        val original = asset(id = 4L, title = "Old", relativePath = "Music/Old/")
        repository.confirmImports(listOf(original), importedAtEpochMillis = 50L)
        val refreshed = asset(id = 4L, title = "New", relativePath = "Music/New/")

        repository.applyReconciliation(
            reconcileLocalAssets(
                discoveredAssets = listOf(refreshed),
                importedMemberships = listOf(ImportedMembership(original.key)),
            ),
            reconciledAtEpochMillis = 80L,
        )

        val record = requireNotNull(repository.getImported(original.key))
        assertEquals(50L, record.importedAtEpochMillis)
        assertEquals("New", record.metadata.title)
        assertEquals("Music/New/", record.metadata.normalizedRelativePath)
        assertEquals(80L, record.lastReconciledAtEpochMillis)
    }

    @Test
    fun permissionFailureAndFolderPolicyChanges_haveNoMembershipDeletionPath() {
        val repository = AtomicFileLocalImportRepository(MemoryStateFile())
        val imported = asset(id = 6L)
        repository.confirmImports(listOf(imported), importedAtEpochMillis = 9L)

        // A failed/permission-denied discovery produces no reconciliation mutation.
        // Folder policy/override writes are independent of imported membership.
        repository.putFolderOverride(FolderScopeOverride("external_primary", "Music/", false, 3))

        assertTrue(repository.getImported(imported.key) != null)
        assertFalse(requireNotNull(repository.getFolderOverride("external_primary", "Music/")).enabled)
    }

    @Test
    fun explicitRemovalIsSingleKeyDurableIdempotentAndReimportableWithoutTombstone() {
        val file = MemoryStateFile()
        val repository = AtomicFileLocalImportRepository(file)
        val first = asset(id = 7L)
        val removed = asset(id = 8L, title = "Same title", relativePath = "Music/Same/")
        val last = asset(id = 9L)
        repository.confirmImports(listOf(first, removed, last), importedAtEpochMillis = 1L)
        val canonicalBefore = canonicalLocalSongId(removed.key)

        repository.removeImport(removed.key)
        repository.removeImport(MediaStoreAssetKey("external_primary", 999L))

        assertEquals(setOf(first.key, last.key), repository.listImported().mapTo(hashSetOf()) { it.key })
        assertNull(repository.getImported(removed.key))
        val reopened = AtomicFileLocalImportRepository(file)
        assertEquals(setOf(first.key, last.key), reopened.listImported().mapTo(hashSetOf()) { it.key })

        val staleReconciliation = reconcileLocalAssets(
            discoveredAssets = listOf(removed),
            importedMemberships = listOf(ImportedMembership(removed.key)),
        )
        reopened.applyReconciliation(staleReconciliation, reconciledAtEpochMillis = 2L)
        assertNull(reopened.getImported(removed.key))

        val rediscovered = reconcileLocalAssets(
            listOf(removed),
            reopened.listImported().map { ImportedMembership(it.key) },
        )
        assertEquals(listOf(removed.key), rediscovered.candidates.map { it.key })
        assertEquals(CandidateSelection.empty(), rediscovered.candidateSelection)

        reopened.confirmImports(listOf(removed), importedAtEpochMillis = 3L)
        assertEquals(removed.key, requireNotNull(reopened.getImported(removed.key)).key)
        assertEquals(canonicalBefore, canonicalLocalSongId(removed.key))

        val differentIdentitySameMetadata = asset(
            volume = "other-volume",
            id = 999L,
            title = removed.title,
            relativePath = removed.folderScope.relativePath,
        )
        assertNull(reopened.getImported(differentIdentitySameMetadata.key))
    }

    @Test
    fun backupRulesExcludeWholeLocalImportDirectoryFromCloudTransferAndLegacyBackup() {
        val extraction = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val legacy = File("src/main/res/xml/backup_rules.xml").readText()
        val exclusion = "<exclude domain=\"file\" path=\"local_import/\" />"

        assertTrue(extraction.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>").contains(exclusion))
        assertTrue(extraction.substringAfter("<device-transfer>").substringBefore("</device-transfer>").contains(exclusion))
        assertTrue(legacy.contains(exclusion))
    }

    private fun asset(
        volume: String = "external_primary",
        id: Long = 1L,
        title: String? = "Title",
        artist: String? = "Artist",
        relativePath: String? = "Music/",
    ) = DiscoveredAsset(
        key = MediaStoreAssetKey(volume, id),
        contentUri = ContentUri("content://media/$volume/audio/media/$id"),
        durationMs = 120_000L,
        folderScope = FolderScope(FolderCategory.Music, relativePath),
        formatEligibility = FormatEligibility.Supported,
        declaredFormat = "mp3",
        title = title,
        artist = artist,
        album = null,
        fileName = "same-file.mp3",
    )

    private class MemoryStateFile(initial: String? = null) : LocalImportStateFile {
        @Volatile var committed: String? = initial
        @Volatile var failWrites: Boolean = false

        override fun read(): String? = committed

        override fun write(payload: String) {
            if (failWrites) throw LocalImportStorageException("simulated write failure")
            committed = payload
        }
    }

    private class TwoHandleRaceStateFile : LocalImportStateFile {
        @Volatile private var committed: String? = null
        private val initialReaders = CountDownLatch(2)
        private val initialReadCount = AtomicInteger(0)

        @Synchronized
        override fun write(payload: String) {
            committed = payload
        }

        override fun read(): String? {
            val snapshot = committed
            if (snapshot == null && initialReadCount.incrementAndGet() <= 2) {
                initialReaders.countDown()
                initialReaders.await(250, TimeUnit.MILLISECONDS)
            }
            return snapshot
        }
    }

    private class ObservingStateFile : LocalImportStateFile {
        @Volatile private var committed: String? = null
        private val activeWrites = AtomicInteger(0)
        val maxConcurrentWrites = AtomicInteger(0)

        override fun read(): String? = committed

        override fun write(payload: String) {
            val active = activeWrites.incrementAndGet()
            maxConcurrentWrites.getAndUpdate { previous -> maxOf(previous, active) }
            try {
                Thread.sleep(2)
                committed = payload
            } finally {
                activeWrites.decrementAndGet()
            }
        }
    }
}
