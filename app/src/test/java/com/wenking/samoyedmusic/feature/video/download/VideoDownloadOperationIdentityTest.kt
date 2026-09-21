package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadOperationIdentityTest {
    @Test
    fun legacyOperationIdentityIgnoresResolutionMutableExpectedBytesAndContainer() {
        val admitted = VideoDownloadIdentity.from(rendition(filesize = null, containerFamily = null), expectedTotalBytes = null)
        val resolved = VideoDownloadIdentity.from(rendition(filesize = null, containerFamily = "mp4"), expectedTotalBytes = 8L)

        assertNotEquals(admitted.managedVideoDownloadId, resolved.managedVideoDownloadId)
        assertEquals(
            VideoDownloadOperationId.legacyFromIdentity(admitted),
            VideoDownloadOperationId.legacyFromIdentity(resolved),
        )
    }

    @Test
    fun putAttemptCannotSilentlyReplaceAnotherOperationAtSameManagedIdentity() {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val managedIdentity = identity(expectedTotalBytes = 8L, containerFamily = "mp4")
        val first = attempt(VideoDownloadOperationId("vdo_test_operation_same_managed_01"), managedIdentity)
        val second = attempt(VideoDownloadOperationId("vdo_test_operation_same_managed_02"), managedIdentity)
        repository.putAttempt(first)

        assertThrows(IllegalArgumentException::class.java) { repository.putAttempt(second) }
        assertEquals(first, repository.getAttempt(managedIdentity.managedVideoDownloadId))
    }

    @Test
    fun repositoryRekeyKeepsOneStableOperationAddressForNewManagedIdentity() {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val operationId = VideoDownloadOperationId("vdo_test_operation_0000000000000001")
        val first = attempt(operationId, identity(expectedTotalBytes = null, containerFamily = null))
        val secondIdentity = identity(expectedTotalBytes = 8L, containerFamily = "mp4")
        val second = first.copy(
            managedVideoDownloadId = secondIdentity.managedVideoDownloadId,
            identity = secondIdentity,
            partialPath = "/private/${secondIdentity.managedVideoDownloadId}.part",
        )
        repository.putAttempt(first)

        repository.replaceAttempt(first.managedVideoDownloadId, second)

        assertNull(repository.getAttempt(first.managedVideoDownloadId))
        assertEquals(second, repository.getAttemptByOperationId(operationId))
        assertEquals(second.managedVideoDownloadId, repository.getCurrentManagedVideoDownloadId(operationId))
        assertEquals(setOf(second.managedVideoDownloadId), repository.loadState().activeAttemptsById.keys)
        assertEquals(setOf(operationId), repository.loadState().activeAttemptsById.values.map { it.operationId }.toSet())
    }

    @Test
    fun failedAtomicRekeyLeavesOldOperationMappingAndNeverExposesBothManagedRecords() {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val operationId = VideoDownloadOperationId("vdo_test_operation_0000000000000002")
        val first = attempt(operationId, identity(expectedTotalBytes = null, containerFamily = null))
        val secondIdentity = identity(expectedTotalBytes = 8L, containerFamily = "mp4")
        val second = first.copy(
            managedVideoDownloadId = secondIdentity.managedVideoDownloadId,
            identity = secondIdentity,
            partialPath = "/private/${secondIdentity.managedVideoDownloadId}.part",
        )
        repository.putAttempt(first)
        stateFile.failOnWriteNumber = stateFile.writeCount + 1

        assertThrows(VideoDownloadStorageException::class.java) {
            repository.replaceAttempt(first.managedVideoDownloadId, second)
        }

        val reopenedAfterFailure = AtomicFileVideoDownloadRepository(stateFile)
        assertEquals(first, reopenedAfterFailure.getAttemptByOperationId(operationId))
        assertEquals(setOf(first.managedVideoDownloadId), reopenedAfterFailure.loadState().activeAttemptsById.keys)

        stateFile.failOnWriteNumber = null
        reopenedAfterFailure.replaceAttempt(first.managedVideoDownloadId, second)
        val reopenedAfterSuccess = AtomicFileVideoDownloadRepository(stateFile)
        assertEquals(second, reopenedAfterSuccess.getAttemptByOperationId(operationId))
        assertEquals(setOf(second.managedVideoDownloadId), reopenedAfterSuccess.loadState().activeAttemptsById.keys)
    }

    @Test
    fun legacyV2AttemptRemainsReadableAndOperationAddressSurvivesSubsequentManagedRekey() {
        val legacyIdentity = identity(expectedTotalBytes = null, containerFamily = null)
        val stateFile = MemoryVideoDownloadStateFile(legacyV2ActivePayload(legacyIdentity))
        val repository = AtomicFileVideoDownloadRepository(stateFile)

        val legacyAttempt = requireNotNull(repository.getAttempt(legacyIdentity.managedVideoDownloadId))
        val operationId = legacyAttempt.operationId
        assertEquals(VideoDownloadOperationId.legacyFromIdentity(legacyIdentity), operationId)
        assertEquals(legacyAttempt, repository.getAttemptByOperationId(operationId))

        val resolvedIdentity = identity(expectedTotalBytes = 8L, containerFamily = "mp4")
        val migrated = legacyAttempt.copy(
            managedVideoDownloadId = resolvedIdentity.managedVideoDownloadId,
            identity = resolvedIdentity,
            partialPath = "/private/${resolvedIdentity.managedVideoDownloadId}.part",
        )
        repository.replaceAttempt(legacyAttempt.managedVideoDownloadId, migrated)

        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        assertEquals(operationId, reopened.getAttemptByOperationId(operationId)?.operationId)
        assertEquals(resolvedIdentity.managedVideoDownloadId, reopened.getCurrentManagedVideoDownloadId(operationId))
        assertTrue(requireNotNull(stateFile.committed).contains("\"schemaVersion\":3"))
    }

    @Test
    fun ambiguousLegacyV2AdmissionFingerprintMigratesWithoutDroppingEitherManagedRecord() {
        val unresolved = identity(expectedTotalBytes = null, containerFamily = null)
        val resolved = identity(expectedTotalBytes = 8L, containerFamily = "mp4")
        val stateFile = MemoryVideoDownloadStateFile(legacyV2ActivePayload(unresolved, resolved))

        val migrated = AtomicFileVideoDownloadRepository(stateFile).loadState()

        assertEquals(setOf(unresolved.managedVideoDownloadId, resolved.managedVideoDownloadId), migrated.activeAttemptsById.keys)
        assertEquals(2, migrated.activeAttemptsById.values.map { it.operationId }.toSet().size)
        assertTrue(requireNotNull(stateFile.committed).contains("\"schemaVersion\":3"))
        val reopened = AtomicFileVideoDownloadRepository(stateFile).loadState()
        assertEquals(
            migrated.activeAttemptsById.values.map { it.operationId }.toSet(),
            reopened.activeAttemptsById.values.map { it.operationId }.toSet(),
        )
    }

    @Test
    fun failedLegacyMigrationExposesNoUnpersistedOperationIdentityAndCanRetry() {
        val legacyIdentity = identity(expectedTotalBytes = null, containerFamily = null)
        val stateFile = MemoryVideoDownloadStateFile(legacyV2ActivePayload(legacyIdentity)).apply {
            failOnWriteNumber = 1
        }
        val repository = AtomicFileVideoDownloadRepository(stateFile)

        assertThrows(VideoDownloadStorageException::class.java) { repository.loadState() }
        assertTrue(requireNotNull(stateFile.committed).contains("\"schemaVersion\":2"))

        stateFile.failOnWriteNumber = null
        val migrated = repository.loadState()
        assertEquals(
            VideoDownloadOperationId.legacyFromIdentity(legacyIdentity),
            migrated.activeAttemptsById.values.single().operationId,
        )
        assertTrue(requireNotNull(stateFile.committed).contains("\"schemaVersion\":3"))
    }

    @Test
    fun completedTruthRetainsOperationLookupAndActiveRemovalDropsOperationAddress() {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val operationId = VideoDownloadOperationId("vdo_test_operation_0000000000000003")
        val identity = identity(expectedTotalBytes = 8L, containerFamily = "mp4")
        val attempt = attempt(operationId, identity)
        repository.putAttempt(attempt)

        assertTrue(repository.removeAttempt(attempt.managedVideoDownloadId))
        assertNull(repository.getAttemptByOperationId(operationId))
        assertNull(repository.getCurrentManagedVideoDownloadId(operationId))

        repository.putAttempt(attempt)
        val completed = CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = attempt.presentation,
            asset = VideoPublishedAsset("external_primary", 42L, "content://media/external_primary/video/media/42", 8L),
            completedAtEpochMillis = 99L,
        )
        repository.commitCompleted(attempt.managedVideoDownloadId, completed)

        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        assertNull(reopened.getAttemptByOperationId(operationId))
        assertEquals(completed, reopened.getCompletedByOperationId(operationId))
        assertEquals(completed.managedVideoDownloadId, reopened.getCurrentManagedVideoDownloadId(operationId))
    }

    private fun attempt(operationId: VideoDownloadOperationId, identity: VideoDownloadIdentity) = VideoDownloadAttempt(
        operationId = operationId,
        managedVideoDownloadId = identity.managedVideoDownloadId,
        identity = identity,
        presentation = VideoDownloadPresentation("Operation MV", 120_000L),
        partialPath = "/private/${identity.managedVideoDownloadId}.part",
        phase = VideoDownloadAttemptPhase.Ready,
        updatedAtEpochMillis = 1L,
    )

    private fun identity(expectedTotalBytes: Long?, containerFamily: String?) = VideoDownloadIdentity.from(
        rendition(filesize = null, containerFamily = containerFamily),
        expectedTotalBytes = expectedTotalBytes,
    )

    private fun rendition(filesize: Long?, containerFamily: String?) = VideoRendition(
        videoRef = videoRef(),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = 1280,
        height = 720,
        bitrate = 1_000_000L,
        filesize = filesize,
        providerHash = "operation-hash",
        containerFamily = containerFamily,
    )

    private fun legacyV2ActivePayload(vararg identities: VideoDownloadIdentity): String = """
        {
          "schemaVersion":2,
          "activeAttempts":[${identities.mapIndexed { index, identity -> legacyV2AttemptJson(identity, index) }.joinToString(",")}],
          "completed":[]
        }
    """.trimIndent()

    private fun legacyV2AttemptJson(identity: VideoDownloadIdentity, index: Int): String = """{
            "managedVideoDownloadId":"${identity.managedVideoDownloadId}",
            "identity":{
              "videoRefCanonicalId":"${identity.videoRef.canonicalId()}",
              "providerFamily":"${identity.rendition.providerFamily.name}",
              "codecFamily":"${identity.rendition.codecFamily}",
              "providerTier":"${identity.rendition.providerTier}",
              "width":${identity.rendition.width},
              "height":${identity.rendition.height},
              "bitrate":${identity.rendition.bitrate},
              "declaredFileSize":null,
              "providerHash":"${identity.rendition.providerHash}",
              "containerFamily":${identity.rendition.containerFamily?.let { "\"$it\"" } ?: "null"},
              "expectedTotalBytes":${identity.expectedTotalBytes ?: "null"}
            },
            "presentation":{"title":"Legacy MV $index","durationMs":120000},
            "partialPath":"/private/${identity.managedVideoDownloadId}.part",
            "phase":"Ready",
            "partial":null,
            "publicationIntent":null,
            "ownedMediaStoreAsset":null,
            "publishedAsset":null,
            "updatedAtEpochMillis":${index + 1},
            "failureDetail":null
          }""".trimIndent()

    private fun videoRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "operation-video")
}
