package com.wenking.samoyedmusic.feature.download

import java.io.File

object DownloadCompletionValidator {
    fun validate(
        transferResult: DownloadTransferResult,
        privatePartial: File,
    ): DownloadCompletionValidation {
        val bytesComplete = transferResult as? DownloadTransferResult.BytesComplete
            ?: return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.NotBytesComplete)
        val state = bytesComplete.state
        if (state.phase != DownloadTransferPhase.BytesComplete) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.NotBytesComplete)
        }
        if (!privatePartial.exists() || !privatePartial.isFile) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.MissingPartial)
        }
        val actualLength = privatePartial.length()
        if (actualLength <= 0L) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.EmptyPartial)
        }
        val partial = state.partial
            ?: return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.MissingCheckpoint)
        val expected = state.expectedBytes ?: partial.expectedFileSize
            ?: return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.MissingExpectedSize)
        if (expected <= 0L || actualLength != expected || state.bytesTransferred != expected ||
            partial.bytesStored != expected || partial.expectedFileSize != expected
        ) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.SizeMismatch)
        }
        if (state.requestIdentity != partial.requestIdentity) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.IdentityMismatch)
        }
        if (partial.requestedQuality != state.requestIdentity.requestedQuality) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.QualityMismatch)
        }
        val mapping = containerMapping(partial.containerFamily, partial.extension)
            ?: return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.UnsupportedContainer)
        if (!partial.extension.equals(mapping.extension, ignoreCase = true)) {
            return DownloadCompletionValidation.Rejected(DownloadCompletionRejection.ExtensionMismatch)
        }
        return DownloadCompletionValidation.Valid(
            ValidatedDownloadArtifact(
                requestIdentity = state.requestIdentity,
                requestedQuality = partial.requestedQuality,
                resolvedQuality = partial.resolvedQuality,
                providerRenditionHash = partial.providerRenditionHash,
                providerHashIsVerifiedChecksum = false,
                containerFamily = partial.containerFamily,
                extension = mapping.extension,
                mimeType = mapping.mimeType,
                expectedFileSize = expected,
                byteSize = actualLength,
                partialDescriptor = partial,
            ),
        )
    }

    private fun containerMapping(
        container: DownloadContainerFamily,
        extension: String,
    ): ContainerMapping? = when (container) {
        DownloadContainerFamily.Mp3 -> ContainerMapping("mp3", "audio/mpeg")
        DownloadContainerFamily.Flac -> ContainerMapping("flac", "audio/flac")
        DownloadContainerFamily.ProviderOriginal -> providerOriginalMapping(extension)
        DownloadContainerFamily.Unknown -> null
    }

    private fun providerOriginalMapping(extension: String): ContainerMapping? = when (extension.trim().lowercase()) {
        "m4a" -> ContainerMapping("m4a", "audio/mp4")
        "aac" -> ContainerMapping("aac", "audio/aac")
        "ogg" -> ContainerMapping("ogg", "audio/ogg")
        "oga" -> ContainerMapping("oga", "audio/ogg")
        "opus" -> ContainerMapping("opus", "audio/ogg")
        "wav" -> ContainerMapping("wav", "audio/wav")
        "wma" -> ContainerMapping("wma", "audio/x-ms-wma")
        else -> null
    }

    private data class ContainerMapping(val extension: String, val mimeType: String)
}
