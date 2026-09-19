package com.wenking.samoyedmusic.feature.download.data.persistence

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.download.CompletedDownload
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttempt
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAvailability
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedDownloadPersistenceTest {
    @Test
    fun stateRoundTripsRestartableAttemptAndCompletedDownloadWithoutEphemeralUrl() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val attempt = attempt()
        repository.putAttempt(attempt)

        val completed = completed()
        repository.commitCompleted(attempt.managedDownloadId, completed)

        val payload = requireNotNull(file.committed)
        val reopened = AtomicFileManagedDownloadRepository(file).loadState()
        assertTrue(payload.contains("\"schemaVersion\":1"))
        assertFalse(payload.contains("cdn.example"))
        assertFalse(payload.contains("sourceCandidates"))
        assertTrue(reopened.activeAttemptsById.isEmpty())
        assertEquals(completed, reopened.completedById.getValue(completed.managedDownloadId))
        assertEquals(AudioQuality.Standard, reopened.completedById.getValue(completed.managedDownloadId).requestedQuality)
        assertEquals(AudioQuality.SuperQuality, reopened.completedById.getValue(completed.managedDownloadId).resolvedQuality)
    }

    @Test
    fun activeAttemptRoundTripPreservesRestartableCheckpointAndPublicationTicket() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val attempt = attempt().copy(
            phase = ManagedDownloadAttemptPhase.Publishing,
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 91L),
        )
        repository.putAttempt(attempt)

        val reopened = AtomicFileManagedDownloadRepository(file).loadState().activeAttemptsById.getValue(attempt.managedDownloadId)

        assertEquals(attempt.requestIdentity, reopened.requestIdentity)
        assertEquals(attempt.partialDescriptor, reopened.partialDescriptor)
        assertEquals(attempt.partialPath, reopened.partialPath)
        assertEquals(attempt.providerRenditionHash, reopened.providerRenditionHash)
        assertEquals(attempt.mediaStoreAssetKey, reopened.mediaStoreAssetKey)
    }

    @Test
    fun pausedAttemptRoundTripPreservesCheckpointAndExplicitResumeClassification() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val paused = attempt().copy(
            phase = ManagedDownloadAttemptPhase.Paused,
            expectedFileSize = 8L,
            partialDescriptor = attempt().partialDescriptor?.copy(bytesStored = 4L),
            mediaStoreAssetKey = null,
        )
        repository.putAttempt(paused)

        val reopened = AtomicFileManagedDownloadRepository(file)
            .loadState()
            .activeAttemptsById
            .getValue(paused.managedDownloadId)

        assertEquals(ManagedDownloadAttemptPhase.Paused, reopened.phase)
        assertEquals(4L, reopened.partialDescriptor?.bytesStored)
        assertEquals(
            com.wenking.samoyedmusic.feature.download.ManagedDownloadRestartAction.AwaitExplicitResume,
            reopened.phase.restartAction,
        )
    }

    @Test
    fun corruptPayloadFailsClosed() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile("{not-json"))
        assertThrows(ManagedDownloadStorageException::class.java) { repository.loadState() }
    }

    @Test
    fun publicationPhaseWithoutRestartableResolvedCheckpointFailsClosed() {
        assertThrows(IllegalArgumentException::class.java) {
            ManagedDownloadAttempt(
                managedDownloadId = MANAGED_ID,
                requestIdentity = request(),
                presentation = presentation(),
                partialPath = "C:/app/files/downloads/$MANAGED_ID.part",
                phase = ManagedDownloadAttemptPhase.Publishing,
                updatedAtEpochMillis = 1L,
            )
        }
    }

    @Test
    fun writeFailurePreservesPriorCommittedState() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        repository.putAttempt(attempt())
        val committedBefore = file.committed
        file.failWrites = true

        assertThrows(IOException::class.java) { repository.commitCompleted(MANAGED_ID, completed()) }

        assertEquals(committedBefore, file.committed)
    }

    @Test
    fun repositoryEnforcesOneBlockingManagedDownloadPerCanonicalSongAcrossQualities() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        repository.putAttempt(attempt())
        val second = attempt(
            managedId = "second-quality",
            request = DownloadRequestIdentity(songRef(), AudioQuality.HighQuality, HASH),
        )

        assertThrows(IllegalStateException::class.java) { repository.putAttempt(second) }
    }

    @Test
    fun missingCompletedMayBeSupersededButAvailableAndUnverifiedBlockSameSong() {
        val availableRepo = AtomicFileManagedDownloadRepository(MemoryStateFile())
        availableRepo.putCompleted(completed(availability = ManagedDownloadAvailability.Available))
        assertTrue(availableRepo.hasBlockingSong(songRef()))

        val unverifiedRepo = AtomicFileManagedDownloadRepository(MemoryStateFile())
        unverifiedRepo.putCompleted(completed(availability = ManagedDownloadAvailability.Unverified))
        assertTrue(unverifiedRepo.hasBlockingSong(songRef()))

        val missingRepo = AtomicFileManagedDownloadRepository(MemoryStateFile())
        missingRepo.putCompleted(completed(availability = ManagedDownloadAvailability.Missing))
        assertFalse(missingRepo.hasBlockingSong(songRef()))
        missingRepo.putAttempt(attempt(managedId = "replacement"))
        assertTrue(missingRepo.hasBlockingSong(songRef()))
    }

    @Test
    fun twoCompletedDownloadsCannotClaimSameMediaStoreAssetKey() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        repository.putCompleted(completed())
        val otherSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "different-song")
        val other = completed(
            managedId = "other",
            request = DownloadRequestIdentity(otherSong, AudioQuality.Standard, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
            assetKey = MediaStoreAssetKey("external_primary", 91L),
        )

        assertThrows(IllegalStateException::class.java) { repository.putCompleted(other) }
    }

    @Test
    fun activeAndCompletedStateCannotContainTheSameManagedIdentitySimultaneously() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        repository.putAttempt(attempt())

        assertThrows(IllegalStateException::class.java) { repository.putCompleted(completed()) }
    }

    @Test
    fun removeCompletedIsIdempotent() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        repository.putCompleted(completed())
        assertTrue(repository.removeCompleted(MANAGED_ID))
        assertFalse(repository.removeCompleted(MANAGED_ID))
        assertNull(repository.getCompleted(MANAGED_ID))
    }

    private fun attempt(
        managedId: String = MANAGED_ID,
        request: DownloadRequestIdentity = request(),
    ) = ManagedDownloadAttempt(
        managedDownloadId = managedId,
        requestIdentity = request,
        presentation = presentation(),
        partialPath = "C:/app/files/downloads/$managedId.part",
        phase = ManagedDownloadAttemptPhase.TransferBytesComplete,
        resolvedQuality = AudioQuality.SuperQuality,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Flac,
        extension = "flac",
        expectedFileSize = 8L,
        partialDescriptor = DownloadPartialDescriptor(
            requestIdentity = request,
            providerRenditionHash = HASH,
            requestedQuality = request.requestedQuality,
            resolvedQuality = AudioQuality.SuperQuality,
            containerFamily = DownloadContainerFamily.Flac,
            extension = "flac",
            expectedFileSize = 8L,
            bytesStored = 8L,
        ),
        mediaStoreAssetKey = null,
        updatedAtEpochMillis = 123L,
        failureDetail = null,
    )

    private fun completed(
        managedId: String = MANAGED_ID,
        request: DownloadRequestIdentity = request(),
        assetKey: MediaStoreAssetKey = MediaStoreAssetKey("external_primary", 91L),
        availability: ManagedDownloadAvailability = ManagedDownloadAvailability.Available,
    ) = CompletedDownload(
        managedDownloadId = managedId,
        requestIdentity = request,
        songRef = request.songRef,
        requestedQuality = request.requestedQuality,
        resolvedQuality = AudioQuality.SuperQuality,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Flac,
        extension = "flac",
        mimeType = "audio/flac",
        mediaStoreAssetKey = assetKey,
        byteSize = 8L,
        completedAtEpochMillis = 456L,
        presentation = presentation(),
        availability = availability,
    )

    private fun presentation() = ManagedDownloadPresentationMetadata(
        title = "Song",
        artist = "Artist",
        album = "Album",
        artworkUrl = "https://img.example/cover.jpg",
        durationMs = 180_000L,
    )

    private fun request() = DownloadRequestIdentity(songRef(), AudioQuality.Standard, HASH)

    private fun songRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")

    private class MemoryStateFile(initial: String? = null) : ManagedDownloadStateFile {
        var committed: String? = initial
        var failWrites: Boolean = false

        override fun read(): String? = committed

        override fun write(payload: String) {
            if (failWrites) throw IOException("boom")
            committed = payload
        }
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
        const val MANAGED_ID = "managed-1"
    }
}
