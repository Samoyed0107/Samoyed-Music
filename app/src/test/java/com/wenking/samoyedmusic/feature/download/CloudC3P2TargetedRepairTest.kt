package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.RuntimeSessionIncarnation
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudC3P2TargetedRepairTest {
    @Test
    fun stalePausedCloudGeneration_isRetiredBeforeNewGenerationAdmissionPersists() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val gateway = RecordingMediaStoreGateway()
        val coordinator = ManagedDownloadCoordinator(repository, gateway)
        val staleRequest = cloudRequest(KugouBackend.LITE, generation = 7, incarnation = 11)
        val currentRequest = cloudRequest(KugouBackend.LITE, generation = 8, incarnation = 12)
        val stalePartial = tempFile(4)
        val currentPartial = tempFile(0)
        repository.putAttempt(cloudAttempt(staleRequest, stalePartial, ManagedDownloadAttemptPhase.Paused, 4))

        val admission = coordinator.admitTransfer(currentRequest, presentation(), currentPartial, now = 20L)

        assertTrue(admission is ManagedDownloadAdmission.Admitted)
        assertNull(repository.getAttempt(staleRequest.stableId))
        assertEquals(currentRequest, repository.getAttempt(currentRequest.stableId)?.requestIdentity)
        assertFalse(stalePartial.exists())
        assertTrue(currentPartial.exists())
    }

    @Test
    fun standardCloudStartupRecovery_withoutCurrentAuthority_neverPublishesOrCompletes() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val gateway = RecordingMediaStoreGateway()
        val coordinator = ManagedDownloadCoordinator(repository, gateway)
        val request = cloudRequest(KugouBackend.STANDARD, generation = 3, incarnation = 21)
        val partial = tempFile(8)
        repository.putAttempt(cloudAttempt(request, partial, ManagedDownloadAttemptPhase.TransferBytesComplete, 8))

        coordinator.recoverAll(now = 30L)

        assertEquals(0, gateway.insertCount)
        assertNull(repository.getCompleted(request.stableId))
        assertEquals(ManagedDownloadAttemptPhase.Paused, repository.getAttempt(request.stableId)?.phase)
        assertTrue(partial.exists())
    }

    @Test
    fun standardCloudFailedPublishRetry_rejectsStaleFreshAuthorizationBeforePublication() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val gateway = RecordingMediaStoreGateway()
        val coordinator = ManagedDownloadCoordinator(repository, gateway)
        val request = cloudRequest(KugouBackend.STANDARD, generation = 3, incarnation = 21)
        val partial = tempFile(8)
        val failed = cloudAttempt(request, partial, ManagedDownloadAttemptPhase.FailedPublish, 8)
        repository.putAttempt(failed)
        val staleLease = object : DownloadSessionSideEffectLease {
            override fun isCurrent(): Boolean = false
            override fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T> =
                DownloadSessionSideEffectResult.Stale
        }

        val recovered = coordinator.recoverFailedPublicationIfCurrent(
            expected = failed,
            now = 31L,
            freshAuthorization = sourceDescriptor(request, staleLease),
            isAuthorized = { true },
        )

        assertFalse(recovered)
        assertEquals(0, gateway.insertCount)
        assertNull(repository.getCompleted(request.stableId))
        assertEquals(ManagedDownloadAttemptPhase.FailedPublish, repository.getAttempt(request.stableId)?.phase)
    }

    @Test
    fun standardCloudStartupRecovery_withExactCurrentAuthority_publishesAndCompletes() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val gateway = RecordingMediaStoreGateway()
        val coordinator = ManagedDownloadCoordinator(repository, gateway)
        val request = cloudRequest(KugouBackend.STANDARD, generation = 3, incarnation = 21)
        val partial = tempFile(8)
        repository.putAttempt(cloudAttempt(request, partial, ManagedDownloadAttemptPhase.TransferBytesComplete, 8))
        val currentLease = object : DownloadSessionSideEffectLease {
            override fun isCurrent(): Boolean = true
            override fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T> =
                DownloadSessionSideEffectResult.Current(action())
        }

        coordinator.recoverAll(now = 32L) { sourceDescriptor(request, currentLease) }

        assertEquals(1, gateway.insertCount)
        assertNull(repository.getAttempt(request.stableId))
        assertEquals(ManagedDownloadAvailability.Available, repository.getCompleted(request.stableId)?.availability)
        assertFalse(partial.exists())
    }

    @Test
    fun staleStartupSnapshot_cannotPauseReplacementAttemptWithSameStableId() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val gateway = RecordingMediaStoreGateway()
        val coordinator = ManagedDownloadCoordinator(repository, gateway)
        val request = cloudRequest(KugouBackend.STANDARD, generation = 3, incarnation = 21)
        val oldPartial = tempFile(8)
        val replacementPartial = tempFile(0)
        repository.putAttempt(cloudAttempt(request, oldPartial, ManagedDownloadAttemptPhase.TransferBytesComplete, 8))
        val currentLease = object : DownloadSessionSideEffectLease {
            override fun isCurrent(): Boolean = true
            override fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T> =
                DownloadSessionSideEffectResult.Current(action())
        }

        coordinator.recoverAll(now = 33L) { observed ->
            repository.removeAttempt(observed.managedDownloadId)
            repository.putAttempt(
                cloudAttempt(request, replacementPartial, ManagedDownloadAttemptPhase.TransferInProgress, 0).copy(
                    resolvedQuality = null,
                    providerRenditionHash = null,
                    containerFamily = null,
                    extension = null,
                    expectedFileSize = null,
                    partialDescriptor = null,
                ),
            )
            sourceDescriptor(request, currentLease)
        }

        val replacement = requireNotNull(repository.getAttempt(request.stableId))
        assertEquals(ManagedDownloadAttemptPhase.TransferInProgress, replacement.phase)
        assertEquals(replacementPartial.absolutePath, replacement.partialPath)
        assertEquals(0, gateway.insertCount)
    }

    private fun cloudRequest(
        backend: KugouBackend,
        generation: Long,
        incarnation: Long,
    ): DownloadRequestIdentity {
        val namespace = if (backend == KugouBackend.LITE) KugouSessionNamespace.LITE else KugouSessionNamespace.STANDARD
        val native = ProviderNativeCloudDownloadIdentity(
            backend = backend,
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "cloud-user"),
            sessionGeneration = SessionGeneration(generation, namespace, RuntimeSessionIncarnation(incarnation)),
            providerKvId = "kv-17",
            providerHash = HASH,
            fileName = "cloud.mp3",
            expectedFileSize = 8,
            audioId = "701",
            albumAudioId = null,
            durationMs = 180_000,
            bitrate = 128_000,
        )
        return DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Unknown,
            providerContentKey = HASH,
            nativeCloud = native,
            backendProvenance = native.provenance,
        )
    }

    private fun cloudAttempt(
        request: DownloadRequestIdentity,
        partial: File,
        phase: ManagedDownloadAttemptPhase,
        bytesStored: Long,
    ) = ManagedDownloadAttempt(
        managedDownloadId = request.stableId,
        requestIdentity = request,
        presentation = presentation(),
        partialPath = partial.absolutePath,
        phase = phase,
        resolvedQuality = AudioQuality.Unknown,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        expectedFileSize = 8,
        partialDescriptor = DownloadPartialDescriptor(
            requestIdentity = request,
            providerRenditionHash = HASH,
            requestedQuality = AudioQuality.Unknown,
            resolvedQuality = AudioQuality.Unknown,
            containerFamily = DownloadContainerFamily.Mp3,
            extension = "mp3",
            expectedFileSize = 8,
            bytesStored = bytesStored,
        ),
        mediaStoreAssetKey = null,
        updatedAtEpochMillis = 10,
        failureDetail = if (phase == ManagedDownloadAttemptPhase.FailedPublish) "publish failed" else null,
    )

    private fun sourceDescriptor(
        request: DownloadRequestIdentity,
        lease: DownloadSessionSideEffectLease,
    ) = DownloadSourceDescriptor(
        requestIdentity = request,
        requestedQuality = AudioQuality.Unknown,
        resolvedQuality = AudioQuality.Unknown,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = 8,
        durationMs = 180_000,
        sourceCandidates = listOf("https://media.test/cloud.mp3"),
        providerFallback = true,
        authorityScope = DownloadSourceAuthorityScope.CurrentAccountSession,
        transferSessionCurrent = lease::isCurrent,
        transferSessionLease = lease,
    )

    private fun presentation() = ManagedDownloadPresentationMetadata(
        title = "Cloud Song",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000,
    )

    private fun tempFile(size: Int): File =
        kotlin.io.path.createTempFile("cloud-c3-p2", ".part").toFile().apply {
            writeBytes(ByteArray(size))
            deleteOnExit()
        }

    private class MemoryStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            this.payload = payload
        }
    }

    private class RecordingMediaStoreGateway : ManagedDownloadMediaStoreGateway {
        var insertCount = 0
        private val inspections = mutableMapOf<MediaStoreAssetKey, MediaStoreAssetInspection>()
        private val key = MediaStoreAssetKey("external_primary", 901L)

        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket {
            insertCount += 1
            inspections[key] = MediaStoreAssetInspection.Present(0, true)
            return MediaStorePublicationTicket(key)
        }

        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long {
            val size = privatePartial.length()
            inspections[ticket.assetKey] = MediaStoreAssetInspection.Present(size, true)
            return size
        }

        override fun finalize(ticket: MediaStorePublicationTicket): Int {
            val existing = inspections[ticket.assetKey] as? MediaStoreAssetInspection.Present
            inspections[ticket.assetKey] = MediaStoreAssetInspection.Present(existing?.sizeBytes, false)
            return 1
        }

        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            inspections[assetKey] ?: MediaStoreAssetInspection.Missing

        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult {
            inspections.remove(assetKey)
            return MediaStoreDeleteResult.Deleted
        }

        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int = 0
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
