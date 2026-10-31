package com.wenking.samoyedmusic.feature.download.data.persistence

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.RuntimeSessionIncarnation
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.CompletedDownload
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttempt
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAvailability
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.ProviderNativeCloudDownloadIdentity
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedDownloadPersistenceTest {
    private fun nativeRequest() = DownloadRequestIdentity(null, AudioQuality.Standard, HASH,
        com.wenking.samoyedmusic.feature.download.ProviderNativeAlbumDownloadIdentity(41, 52, 63))

    @Test fun nativeAttemptAndCompletedRoundTripWithoutCanonicalSongOrEphemeralAuthority() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val request = nativeRequest()
        val nativeAttempt = attempt(request.stableId, request)
        repository.putAttempt(nativeAttempt)
        assertEquals(nativeAttempt, AtomicFileManagedDownloadRepository(file).getAttempt(request.stableId))
        val nativeCompleted = completed(request.stableId, request)
        repository.commitCompleted(request.stableId, nativeCompleted)
        val reopened = AtomicFileManagedDownloadRepository(file).getCompleted(request.stableId)!!
        assertEquals(nativeCompleted, reopened)
        assertNull(reopened.songRef)
        assertEquals(request.nativeAlbum, reopened.requestIdentity.nativeAlbum)
        assertTrue(file.committed!!.contains("\"backend\":\"LITE\""))
        assertFalse(file.committed!!.contains("sourceCandidates"))
        val local = com.wenking.samoyedmusic.feature.download.completedDownloadLocalTrack(reopened) { "content://media/external/audio/media/91" }!!
        assertEquals(request.sourceKey, local.song.id)
        assertNull(RemoteCatalogRef.parseCanonicalId(local.song.id))
        assertEquals("content://media/external/audio/media/91", local.localLocation)
    }

    @Test fun nativeAndEqualCanonicalLocatorCoexistButSameNativeMemberCannotDuplicate() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val native = nativeRequest()
        val canonical = DownloadRequestIdentity(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "52"), AudioQuality.Standard, HASH)
        repository.putAttempt(attempt(native.stableId, native))
        repository.putAttempt(attempt(canonical.stableId, canonical))
        assertEquals(2, AtomicFileManagedDownloadRepository(file).listAttempts().size)
        val changedHash = DownloadRequestIdentity(null, AudioQuality.Standard, "f".repeat(32), native.nativeAlbum)
        assertTrue(repository.hasBlockingIdentity(changedHash))
        assertThrows(IllegalStateException::class.java) { repository.putAttempt(attempt("duplicate-native", changedHash)) }
    }

    @Test fun cloudNativeAttemptRoundTripsAccountNamespaceGenerationAndProviderFileIdentity() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val native = ProviderNativeCloudDownloadIdentity(
            backend = KugouBackend.LITE,
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "cloud-user"),
            sessionGeneration = SessionGeneration(
                value = 17,
                namespace = KugouSessionNamespace.LITE,
                runtimeIncarnation = RuntimeSessionIncarnation(23),
            ),
            providerKvId = "kv-99",
            providerHash = HASH,
            fileName = "provider original.m4a",
            expectedFileSize = 4096,
            audioId = "701",
            albumAudioId = null,
            durationMs = 180_000,
            bitrate = 256_000,
        )
        val request = DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Unknown,
            providerContentKey = HASH,
            nativeCloud = native,
            backendProvenance = native.provenance,
        )
        val cloudAttempt = ManagedDownloadAttempt(
            managedDownloadId = request.stableId,
            requestIdentity = request,
            presentation = presentation(),
            partialPath = "C:/app/files/downloads/cloud.part",
            phase = ManagedDownloadAttemptPhase.Paused,
            resolvedQuality = AudioQuality.Unknown,
            providerRenditionHash = HASH,
            containerFamily = DownloadContainerFamily.ProviderOriginal,
            extension = "m4a",
            expectedFileSize = 4096,
            partialDescriptor = DownloadPartialDescriptor(
                requestIdentity = request,
                providerRenditionHash = HASH,
                requestedQuality = AudioQuality.Unknown,
                resolvedQuality = AudioQuality.Unknown,
                containerFamily = DownloadContainerFamily.ProviderOriginal,
                extension = "m4a",
                expectedFileSize = 4096,
                bytesStored = 1024,
            ),
            mediaStoreAssetKey = null,
            updatedAtEpochMillis = 123,
            failureDetail = null,
        )

        repository.putAttempt(cloudAttempt)
        val reopened = AtomicFileManagedDownloadRepository(file).getAttempt(request.stableId)!!

        assertEquals(cloudAttempt, reopened)
        assertEquals(native, reopened.requestIdentity.nativeCloud)
        assertNull(reopened.requestIdentity.songRef)
        assertTrue(file.committed!!.contains("\"schemaVersion\":4"))
        assertTrue(file.committed!!.contains("\"identityKind\":\"ProviderNativeCloud\""))
        assertFalse(file.committed!!.contains("sourceCandidates"))
    }

    @Test fun staleCloudAttemptDoesNotBlockNewGenerationButCompletedContentStillDeduplicates() {
        val file = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(file)
        val stale = cloudRequest(generation = 17, runtimeIncarnation = 23)
        val current = cloudRequest(generation = 18, runtimeIncarnation = 24)
        assertEquals(stale.ownershipKey, current.ownershipKey)
        assertFalse(stale.stableId == current.stableId)

        repository.putAttempt(cloudAttempt(stale))
        assertFalse(repository.hasBlockingIdentity(current))

        repository.removeAttempt(stale.stableId)
        repository.putCompleted(cloudCompleted(stale))
        assertTrue(repository.hasBlockingIdentity(current))
    }

    @Test fun v1CanonicalStateMigratesWithoutInventingNativeIdentityAndKeepsStableId() {
        val file = MemoryStateFile()
        AtomicFileManagedDownloadRepository(file).putAttempt(attempt())
        file.committed = file.committed!!.replace("\"schemaVersion\":4", "\"schemaVersion\":1")
            .replace("\"identityKind\":\"CanonicalSong\",", "")
            .replace("\"backend\":\"STANDARD\",", "")
        val legacy = AtomicFileManagedDownloadRepository(file).getAttempt(MANAGED_ID)!!
        assertEquals(KugouBackendProvenance.UnknownLegacy, legacy.requestIdentity.backendProvenance)
        assertEquals(request().songRef, legacy.requestIdentity.songRef)
        assertEquals(request().requestedQuality, legacy.requestIdentity.requestedQuality)
        assertEquals(request().providerContentKey, legacy.requestIdentity.providerContentKey)
        assertNull(legacy.requestIdentity.nativeAlbum)
        AtomicFileManagedDownloadRepository(file).putAttempt(legacy)
        assertTrue(file.committed!!.contains("\"schemaVersion\":4"))
    }

    @Test fun malformedOrWrongBackendNativePersistenceFailsClosed() {
        val file = MemoryStateFile()
        AtomicFileManagedDownloadRepository(file).putAttempt(attempt(nativeRequest().stableId, nativeRequest()))
        val original = file.committed!!
        listOf(
            original.replace("\"backend\":\"LITE\"", "\"backend\":\"STANDARD\""),
            original.replace("\"audioId\":63", "\"audioId\":0"),
            original.replace("\"albumAudioId\":52,", ""),
            original.replace("ProviderNativeAlbum", "UnknownIdentity"),
        ).forEach { payload ->
            file.committed = payload
            assertThrows(ManagedDownloadStorageException::class.java) { AtomicFileManagedDownloadRepository(file).loadState() }
        }
    }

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
        assertTrue(payload.contains("\"schemaVersion\":4"))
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
    fun repositoryQualifiesBlockingIdentityByBackendAndQuality() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val standard = attempt()
        repository.putAttempt(standard)
        val highQuality = attempt(
            managedId = "second-quality",
            request = DownloadRequestIdentity(songRef(), AudioQuality.HighQuality, HASH),
        )
        repository.putAttempt(highQuality)
        assertEquals(2, repository.listAttempts().size)

        val duplicateStandard = attempt(
            managedId = "duplicate-standard",
            request = DownloadRequestIdentity(songRef(), AudioQuality.Standard, "f".repeat(32)),
        )
        assertThrows(IllegalStateException::class.java) { repository.putAttempt(duplicateStandard) }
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

    private fun cloudRequest(
        generation: Long,
        runtimeIncarnation: Long,
    ): DownloadRequestIdentity {
        val native = ProviderNativeCloudDownloadIdentity(
            backend = KugouBackend.LITE,
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "cloud-user"),
            sessionGeneration = SessionGeneration(
                value = generation,
                namespace = KugouSessionNamespace.LITE,
                runtimeIncarnation = RuntimeSessionIncarnation(runtimeIncarnation),
            ),
            providerKvId = "kv-99",
            providerHash = HASH,
            fileName = "provider original.m4a",
            expectedFileSize = 4096,
            audioId = "701",
            albumAudioId = null,
            durationMs = 180_000,
            bitrate = 256_000,
        )
        return DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Unknown,
            providerContentKey = HASH,
            nativeCloud = native,
            backendProvenance = native.provenance,
        )
    }

    private fun cloudAttempt(request: DownloadRequestIdentity) = ManagedDownloadAttempt(
        managedDownloadId = request.stableId,
        requestIdentity = request,
        presentation = presentation(),
        partialPath = "C:/app/files/downloads/cloud-stale.part",
        phase = ManagedDownloadAttemptPhase.Paused,
        resolvedQuality = AudioQuality.Unknown,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.ProviderOriginal,
        extension = "m4a",
        expectedFileSize = 4096,
        partialDescriptor = null,
        mediaStoreAssetKey = null,
        updatedAtEpochMillis = 123,
        failureDetail = null,
    )

    private fun cloudCompleted(request: DownloadRequestIdentity) = CompletedDownload(
        managedDownloadId = request.stableId,
        requestIdentity = request,
        songRef = null,
        requestedQuality = AudioQuality.Unknown,
        resolvedQuality = AudioQuality.Unknown,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.ProviderOriginal,
        extension = "m4a",
        mimeType = "audio/mp4",
        mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 99L),
        byteSize = 4096,
        completedAtEpochMillis = 456,
        presentation = presentation(),
        availability = ManagedDownloadAvailability.Available,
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
