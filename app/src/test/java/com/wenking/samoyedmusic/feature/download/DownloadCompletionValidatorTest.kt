package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadCompletionValidatorTest {
    @Test
    fun validBytesCompleteProducesValidatedMp3ArtifactWithoutHashingProviderEvidence() {
        val partial = tempFile(8)
        val result = bytesComplete(expected = 8, container = DownloadContainerFamily.Mp3, extension = "mp3")

        val validation = DownloadCompletionValidator.validate(result, partial)

        val valid = validation as DownloadCompletionValidation.Valid
        assertEquals(8L, valid.artifact.byteSize)
        assertEquals("audio/mpeg", valid.artifact.mimeType)
        assertEquals(HASH, valid.artifact.providerRenditionHash)
        assertFalse(valid.artifact.providerHashIsVerifiedChecksum)
    }

    @Test
    fun flacMapsToAudioFlac() {
        val partial = tempFile(8)
        val result = bytesComplete(expected = 8, container = DownloadContainerFamily.Flac, extension = "flac")

        val valid = DownloadCompletionValidator.validate(result, partial) as DownloadCompletionValidation.Valid

        assertEquals("audio/flac", valid.artifact.mimeType)
        assertEquals(AudioQuality.SuperQuality, valid.artifact.resolvedQuality)
    }

    @Test
    fun providerOriginalCommonAudioContainersKeepExactExtensionAndMime() {
        for ((extension, mime) in listOf(
            "m4a" to "audio/mp4",
            "aac" to "audio/aac",
            "ogg" to "audio/ogg",
            "opus" to "audio/ogg",
            "wav" to "audio/wav",
            "wma" to "audio/x-ms-wma",
        )) {
            val validation = DownloadCompletionValidator.validate(
                bytesComplete(
                    expected = 8,
                    container = DownloadContainerFamily.ProviderOriginal,
                    extension = extension,
                ),
                tempFile(8),
            ) as DownloadCompletionValidation.Valid
            assertEquals(extension, validation.artifact.extension)
            assertEquals(mime, validation.artifact.mimeType)
        }
    }

    @Test
    fun zeroByteFileIsRejected() {
        val result = bytesComplete(expected = 8)
        val validation = DownloadCompletionValidator.validate(result, tempFile(0))
        assertTrue(validation is DownloadCompletionValidation.Rejected)
    }

    @Test
    fun shorterAndLongerPhysicalFilesAreRejected() {
        val result = bytesComplete(expected = 8)
        assertTrue(DownloadCompletionValidator.validate(result, tempFile(7)) is DownloadCompletionValidation.Rejected)
        assertTrue(DownloadCompletionValidator.validate(result, tempFile(9)) is DownloadCompletionValidation.Rejected)
    }

    @Test
    fun transferStatePartialAndExpectedSizeMustAgree() {
        val source = descriptor(expected = 8)
        val partial = DownloadPartialDescriptor.from(source, 7)
        val state = DownloadTransferState(
            requestIdentity = source.requestIdentity,
            phase = DownloadTransferPhase.BytesComplete,
            bytesTransferred = 8,
            expectedBytes = 8,
            partial = partial,
        )
        val result = DownloadTransferResult.BytesComplete(state)

        assertTrue(DownloadCompletionValidator.validate(result, tempFile(8)) is DownloadCompletionValidation.Rejected)
    }

    @Test
    fun awaitingValidationIsNeverPublishable() {
        val source = descriptor(expected = null)
        val partial = DownloadPartialDescriptor.from(source, 8)
        val result = DownloadTransferResult.AwaitingValidation(
            DownloadTransferState(
                requestIdentity = source.requestIdentity,
                phase = DownloadTransferPhase.AwaitingValidation,
                bytesTransferred = 8,
                expectedBytes = null,
                partial = partial,
            ),
        )

        assertTrue(DownloadCompletionValidator.validate(result, tempFile(8)) is DownloadCompletionValidation.Rejected)
    }

    @Test
    fun unknownContainerAndExtensionMismatchAreRejected() {
        val unknown = bytesComplete(expected = 8, container = DownloadContainerFamily.Unknown, extension = "bin")
        val mismatch = bytesComplete(expected = 8, container = DownloadContainerFamily.Mp3, extension = "flac")

        assertTrue(DownloadCompletionValidator.validate(unknown, tempFile(8)) is DownloadCompletionValidation.Rejected)
        assertTrue(DownloadCompletionValidator.validate(mismatch, tempFile(8)) is DownloadCompletionValidation.Rejected)
    }

    @Test
    fun durablePhaseContractDefinesOwnershipRestartAndVisibility() {
        assertFalse(ManagedDownloadAttemptPhase.TransferInProgress.completedVisible)
        assertEquals(ManagedDownloadPrivatePartialOwnership.Retained, ManagedDownloadAttemptPhase.TransferBytesComplete.privatePartialOwnership)
        assertEquals(ManagedDownloadMediaStoreOwnership.PendingOrNone, ManagedDownloadAttemptPhase.Publishing.mediaStoreOwnership)
        assertEquals(ManagedDownloadMediaStoreOwnership.Finalized, ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit.mediaStoreOwnership)
        assertEquals(ManagedDownloadRestartAction.ResumeTransfer, ManagedDownloadAttemptPhase.TransferInProgress.restartAction)
        assertEquals(ManagedDownloadRestartAction.PublishValidatedBytes, ManagedDownloadAttemptPhase.TransferBytesComplete.restartAction)
        assertEquals(ManagedDownloadRestartAction.ReconcilePublication, ManagedDownloadAttemptPhase.Publishing.restartAction)
        assertEquals(ManagedDownloadRestartAction.CommitFinalizedPublication, ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit.restartAction)

        val completed = CompletedDownload(
            managedDownloadId = "managed",
            requestIdentity = request(),
            songRef = request().songRef,
            requestedQuality = AudioQuality.Standard,
            resolvedQuality = AudioQuality.Standard,
            providerRenditionHash = HASH,
            containerFamily = DownloadContainerFamily.Mp3,
            extension = "mp3",
            mimeType = "audio/mpeg",
            mediaStoreAssetKey = com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey("external_primary", 7L),
            byteSize = 8L,
            completedAtEpochMillis = 1L,
            presentation = ManagedDownloadPresentationMetadata("Song", "Artist", null, null, 120_000L),
            availability = ManagedDownloadAvailability.Available,
        )
        assertTrue(completed.completedVisible)
        assertEquals(ManagedDownloadPrivatePartialOwnership.CleanupOnly, completed.privatePartialOwnership)
        assertEquals(ManagedDownloadMediaStoreOwnership.Finalized, completed.mediaStoreOwnership)
        assertEquals(ManagedDownloadRestartAction.ReconcileCompleted, completed.restartAction)
    }

    private fun bytesComplete(
        expected: Long,
        container: DownloadContainerFamily = DownloadContainerFamily.Mp3,
        extension: String = "mp3",
    ): DownloadTransferResult.BytesComplete {
        val source = descriptor(expected, container, extension)
        val partial = DownloadPartialDescriptor.from(source, expected)
        return DownloadTransferResult.BytesComplete(
            DownloadTransferState(
                requestIdentity = source.requestIdentity,
                phase = DownloadTransferPhase.BytesComplete,
                bytesTransferred = expected,
                expectedBytes = expected,
                partial = partial,
            ),
        )
    }

    private fun descriptor(
        expected: Long?,
        container: DownloadContainerFamily = DownloadContainerFamily.Mp3,
        extension: String = "mp3",
    ): DownloadSourceDescriptor = DownloadSourceDescriptor(
        requestIdentity = request(),
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = if (container == DownloadContainerFamily.Flac) AudioQuality.SuperQuality else AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = container,
        extension = extension,
        bitrate = 128_000,
        expectedFileSize = expected,
        durationMs = 180_000,
        sourceCandidates = listOf("https://cdn.example/token.mp3"),
        providerFallback = false,
    )

    private fun request() = DownloadRequestIdentity(
        songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
        requestedQuality = AudioQuality.Standard,
        providerContentKey = HASH,
    )

    private fun tempFile(size: Int): File = kotlin.io.path.createTempFile("d1b-validator", ".part").toFile().apply {
        deleteOnExit()
        writeBytes(ByteArray(size) { it.toByte() })
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
