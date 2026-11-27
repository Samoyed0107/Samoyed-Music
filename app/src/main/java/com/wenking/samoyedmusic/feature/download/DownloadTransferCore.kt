package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferEngine
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.ByteTransferControl
import com.wenking.samoyedmusic.core.transfer.ByteTransferFailure
import com.wenking.samoyedmusic.core.transfer.ByteTransferFileAccess
import com.wenking.samoyedmusic.core.transfer.ByteTransferNetworkStage
import com.wenking.samoyedmusic.core.transfer.ByteTransferOutcome
import com.wenking.samoyedmusic.core.transfer.SystemByteTransferFileAccess
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

typealias DownloadTransferCommand = ByteTransferCommand
typealias DownloadTransferControl = ByteTransferControl
typealias DownloadTransferResponse = ByteRangeTransferResponse
typealias DownloadTransferTransport = ByteRangeTransferTransport

interface DownloadPartialFileAccess : ByteTransferFileAccess

internal fun DownloadPartialFileAccess.truncateTo(file: File, length: Long) {
    require(length >= 0L)
    RandomAccessFile(file, "rw").use { it.setLength(length) }
}

object SystemDownloadPartialFileAccess : DownloadPartialFileAccess {
    override fun ensureParent(file: File) = SystemByteTransferFileAccess.ensureParent(file)
    override fun exists(file: File): Boolean = SystemByteTransferFileAccess.exists(file)
    override fun length(file: File): Long = SystemByteTransferFileAccess.length(file)
    override fun truncate(file: File) = SystemByteTransferFileAccess.truncate(file)
    override fun delete(file: File) = SystemByteTransferFileAccess.delete(file)
    override fun openOutput(file: File, append: Boolean): OutputStream =
        SystemByteTransferFileAccess.openOutput(file, append)
}

/** Serializable-by-value transfer checkpoint; it owns no process, stream, or URL identity. */
data class DownloadPartialDescriptor(
    val requestIdentity: DownloadRequestIdentity,
    val providerRenditionHash: String,
    val requestedQuality: com.wenking.samoyedmusic.core.model.AudioQuality,
    val resolvedQuality: com.wenking.samoyedmusic.core.model.AudioQuality,
    val containerFamily: DownloadContainerFamily,
    val extension: String,
    val expectedFileSize: Long?,
    val bytesStored: Long,
) {
    init {
        require(providerRenditionHash.isNotBlank())
        require(extension.isNotBlank() || containerFamily == DownloadContainerFamily.Unknown)
        require(bytesStored >= 0L)
    }

    fun isCompatibleWith(source: DownloadSourceDescriptor): Boolean {
        val expected = expectedFileSize ?: return false
        val newlyExpected = source.expectedFileSize ?: return false
        return requestIdentity == source.requestIdentity &&
            providerRenditionHash.equals(source.providerRenditionHash, ignoreCase = true) &&
            requestedQuality == source.requestedQuality &&
            resolvedQuality == source.resolvedQuality &&
            containerFamily == source.containerFamily &&
            extension.equals(source.extension, ignoreCase = true) &&
            expected == newlyExpected &&
            bytesStored <= expected
    }

    companion object {
        fun from(source: DownloadSourceDescriptor, bytesStored: Long) = DownloadPartialDescriptor(
            requestIdentity = source.requestIdentity,
            providerRenditionHash = source.providerRenditionHash,
            requestedQuality = source.requestedQuality,
            resolvedQuality = source.resolvedQuality,
            containerFamily = source.containerFamily,
            extension = source.extension,
            expectedFileSize = source.expectedFileSize,
            bytesStored = bytesStored,
        )
    }
}

enum class DownloadTransferPhase {
    Downloading,
    Paused,
    Cancelled,
    RetryableFailure,
    AwaitingValidation,
    BytesComplete,
    ;

    /** Terminal only for this byte-transfer runtime; never implies product Completed Download. */
    val isTransferTerminal: Boolean
        get() = this == Cancelled || this == AwaitingValidation || this == BytesComplete
}

data class DownloadTransferState(
    val requestIdentity: DownloadRequestIdentity,
    val phase: DownloadTransferPhase,
    val bytesTransferred: Long,
    val expectedBytes: Long?,
    val partial: DownloadPartialDescriptor?,
) {
    val isTransferTerminal: Boolean
        get() = phase.isTransferTerminal

    val progressFraction: Double?
        get() = expectedBytes
            ?.takeIf { it > 0L }
            ?.let { expected -> (bytesTransferred.toDouble() / expected.toDouble()).coerceIn(0.0, 1.0) }
}

sealed interface DownloadTransferFailure {
    data class Network(val detail: String? = null) : DownloadTransferFailure
    data class PrematureEof(val expected: Long, val actual: Long) : DownloadTransferFailure
    data class SizeMismatch(val expected: Long, val actual: Long) : DownloadTransferFailure
    data class InvalidRange(val detail: String) : DownloadTransferFailure
    data class Io(val detail: String? = null) : DownloadTransferFailure
    data object NoSourceCandidate : DownloadTransferFailure
}

sealed interface DownloadTransferResult {
    val state: DownloadTransferState

    data class BytesComplete(override val state: DownloadTransferState) : DownloadTransferResult
    data class AwaitingValidation(override val state: DownloadTransferState) : DownloadTransferResult
    data class Paused(override val state: DownloadTransferState) : DownloadTransferResult
    data class Cancelled(override val state: DownloadTransferState) : DownloadTransferResult
    data class Failed(
        override val state: DownloadTransferState,
        val failure: DownloadTransferFailure,
    ) : DownloadTransferResult
}

/**
 * Audio-domain adapter around the media-neutral byte/range mechanism.
 * Source resolution, candidate policy, rendition compatibility, and durable semantics stay here.
 */
class DownloadTransferEngine(
    private val transport: DownloadTransferTransport,
    private val bufferSize: Int = DEFAULT_BUFFER_SIZE,
    private val fileAccess: DownloadPartialFileAccess = SystemDownloadPartialFileAccess,
) {
    init {
        require(bufferSize > 0) { "Download transfer buffer must be positive." }
    }

    fun transfer(
        source: DownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor? = null,
        command: () -> DownloadTransferCommand = { DownloadTransferCommand.Continue },
        onProgress: (DownloadTransferState) -> Unit = {},
        control: DownloadTransferControl = DownloadTransferControl(),
    ): DownloadTransferResult {
        val guardedCommand: () -> DownloadTransferCommand = {
            if (source.transferSessionLease?.isCurrent() == false ||
                source.transferSessionCurrent?.invoke() == false
            ) DownloadTransferCommand.Pause
            else command()
        }
        try {
            fileAccess.ensureParent(partialFile)
        } catch (failure: IOException) {
            return audioIoFailure(source, partialFile, failure)
        } catch (failure: SecurityException) {
            return audioIoFailure(source, partialFile, failure)
        }

        if (source.sourceCandidates.isEmpty()) {
            return failed(source, 0L, null, DownloadTransferFailure.NoSourceCandidate)
        }

        val preflightControlCommand = control.requestedCommand()
        val preflightCommand = preflightControlCommand ?: guardedCommand()
        var preflightCommandPending = preflightControlCommand == null
        val forwardedCommand = {
            if (preflightCommandPending) {
                preflightCommandPending = false
                preflightCommand
            } else {
                guardedCommand()
            }
        }
        val neutral = ByteRangeTransferEngine(
            transport = transport,
            bufferSize = bufferSize,
            fileAccess = sessionGuardedFileAccess(source),
        )
        if (preflightCommand == DownloadTransferCommand.Cancel) {
            return mapOutcome(
                source,
                partialFile,
                neutral.transfer(
                    sourceUrl = source.sourceCandidates.first(),
                    destination = partialFile,
                    startByte = 0L,
                    expectedTotalBytes = source.expectedFileSize,
                    command = forwardedCommand,
                    control = control,
                ),
            )
        }

        var startByte = try {
            compatibleOffset(source, partialFile, recordedPartial)
        } catch (failure: IOException) {
            return audioIoFailure(source, partialFile, failure)
        } catch (failure: SecurityException) {
            return audioIoFailure(source, partialFile, failure)
        }

        var lastOpenFailure: ByteTransferOutcome.Failed? = null
        source.sourceCandidates.forEach { candidate ->
            val outcome = neutral.transfer(
                sourceUrl = candidate,
                destination = partialFile,
                startByte = startByte,
                expectedTotalBytes = source.expectedFileSize,
                command = forwardedCommand,
                onProgress = { progress ->
                    onProgress(
                        state(
                            source = source,
                            phase = DownloadTransferPhase.Downloading,
                            bytes = progress.bytesTransferred,
                            partial = DownloadPartialDescriptor.from(source, progress.bytesTransferred),
                        ),
                    )
                },
                control = control,
            )
            val failure = (outcome as? ByteTransferOutcome.Failed)?.failure
            if (failure is ByteTransferFailure.Network &&
                failure.stage == ByteTransferNetworkStage.Open &&
                control.requestedCommand() == null
            ) {
                lastOpenFailure = outcome
                startByte = outcome.bytesTransferred
            } else {
                return mapOutcome(source, partialFile, outcome)
            }
        }

        return mapOutcome(
            source,
            partialFile,
            lastOpenFailure ?: ByteTransferOutcome.Failed(
                bytesTransferred = startByte,
                expectedTotalBytes = source.expectedFileSize,
                failure = ByteTransferFailure.Network("No source candidate could be opened.", ByteTransferNetworkStage.Open),
            ),
        )
    }

    /**
     * Production Lite uses transferSessionLease so the actual physical write shares Auth's
     * transition lock with logout/invalidation. Callback-only sources are a test/fallback seam:
     * if revocation happens while their delegated write blocks, restore the exact pre-write length.
     */
    private fun sessionGuardedFileAccess(source: DownloadSourceDescriptor): DownloadPartialFileAccess {
        val lease = source.transferSessionLease
        val current = source.transferSessionCurrent
        if (lease == null && current == null) return fileAccess
        return object : DownloadPartialFileAccess by fileAccess {
            override fun openOutput(file: File, append: Boolean): OutputStream {
                val delegate = fileAccess.openOutput(file, append)
                return object : FilterOutputStream(delegate) {
                    override fun write(b: Int) {
                        val one = byteArrayOf(b.toByte())
                        write(one, 0, 1)
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        val before = fileAccess.length(file)
                        if (lease != null) {
                            when (lease.runIfCurrent { out.write(b, off, len) }) {
                                is DownloadSessionSideEffectResult.Current -> Unit
                                DownloadSessionSideEffectResult.Stale ->
                                    throw IOException("Download session was revoked before file write.")
                            }
                            return
                        }
                        if (current?.invoke() == false) {
                            throw IOException("Download session was revoked before file write.")
                        }
                        out.write(b, off, len)
                        if (current?.invoke() == false) {
                            runCatching { out.flush() }
                            runCatching { out.close() }
                            fileAccess.truncateTo(file, before)
                            throw IOException("Download session was revoked during file write.")
                        }
                    }
                }
            }
        }
    }

    internal fun settleExternalCommand(
        source: DownloadSourceDescriptor,
        partialFile: File,
        command: DownloadTransferCommand,
        bytesHint: Long,
    ): DownloadTransferResult {
        val neutral = ByteRangeTransferEngine(
            transport = transport,
            bufferSize = bufferSize,
            fileAccess = fileAccess,
        )
        return mapOutcome(
            source,
            partialFile,
            neutral.settleExternalCommand(
                destination = partialFile,
                command = command,
                bytesHint = bytesHint,
                expectedTotalBytes = source.expectedFileSize,
            ),
        )
    }

    @Throws(IOException::class, SecurityException::class)
    private fun compatibleOffset(
        source: DownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor?,
    ): Long {
        if (recordedPartial == null || !fileAccess.exists(partialFile)) return 0L
        val actualLength = fileAccess.length(partialFile)
        if (actualLength != recordedPartial.bytesStored) return 0L
        return actualLength.takeIf { recordedPartial.isCompatibleWith(source) } ?: 0L
    }

    private fun mapOutcome(
        source: DownloadSourceDescriptor,
        partialFile: File,
        outcome: ByteTransferOutcome,
    ): DownloadTransferResult = when (outcome) {
        is ByteTransferOutcome.Complete -> DownloadTransferResult.BytesComplete(
            state(
                source,
                DownloadTransferPhase.BytesComplete,
                outcome.bytesTransferred,
                DownloadPartialDescriptor.from(source, outcome.bytesTransferred),
            ),
        )
        is ByteTransferOutcome.AwaitingValidation -> DownloadTransferResult.AwaitingValidation(
            state(
                source,
                DownloadTransferPhase.AwaitingValidation,
                outcome.bytesTransferred,
                DownloadPartialDescriptor.from(source, outcome.bytesTransferred),
            ),
        )
        is ByteTransferOutcome.Paused -> DownloadTransferResult.Paused(
            state(
                source,
                DownloadTransferPhase.Paused,
                outcome.bytesTransferred,
                outcome.bytesTransferred.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) },
            ),
        )
        is ByteTransferOutcome.Cancelled -> cancelAudioPartial(source, partialFile, outcome)
        is ByteTransferOutcome.Failed -> {
            val audioFailure = when (val failure = outcome.failure) {
                is ByteTransferFailure.Network -> DownloadTransferFailure.Network(failure.detail)
                is ByteTransferFailure.PrematureEof -> DownloadTransferFailure.PrematureEof(failure.expected, failure.actual)
                is ByteTransferFailure.SizeMismatch -> DownloadTransferFailure.SizeMismatch(failure.expected, failure.actual)
                is ByteTransferFailure.InvalidRange -> DownloadTransferFailure.InvalidRange(failure.detail)
                is ByteTransferFailure.Io -> DownloadTransferFailure.Io(failure.detail)
            }
            failed(
                source = source,
                bytes = outcome.bytesTransferred,
                partial = outcome.bytesTransferred.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) },
                failure = audioFailure,
            )
        }
    }

    private fun cancelAudioPartial(
        source: DownloadSourceDescriptor,
        partialFile: File,
        outcome: ByteTransferOutcome.Cancelled,
    ): DownloadTransferResult {
        try {
            if (fileAccess.exists(partialFile)) fileAccess.delete(partialFile)
            if (fileAccess.exists(partialFile)) {
                return audioIoFailure(
                    source,
                    partialFile,
                    IOException("Partial cleanup did not remove the file."),
                    outcome.bytesTransferred,
                )
            }
        } catch (failure: IOException) {
            return audioIoFailure(source, partialFile, failure, outcome.bytesTransferred)
        } catch (failure: SecurityException) {
            return audioIoFailure(source, partialFile, failure, outcome.bytesTransferred)
        }
        return DownloadTransferResult.Cancelled(
            state(source, DownloadTransferPhase.Cancelled, outcome.bytesTransferred, null),
        )
    }

    private fun failed(
        source: DownloadSourceDescriptor,
        bytes: Long,
        partial: DownloadPartialDescriptor?,
        failure: DownloadTransferFailure,
    ): DownloadTransferResult.Failed = DownloadTransferResult.Failed(
        state = state(source, DownloadTransferPhase.RetryableFailure, bytes, partial),
        failure = failure,
    )

    private fun audioIoFailure(
        source: DownloadSourceDescriptor,
        partialFile: File,
        failure: Throwable,
        bytesHint: Long = 0L,
    ): DownloadTransferResult.Failed {
        val bytes = try {
            if (fileAccess.exists(partialFile)) fileAccess.length(partialFile) else 0L
        } catch (_: IOException) {
            bytesHint
        } catch (_: SecurityException) {
            bytesHint
        }
        return failed(
            source = source,
            bytes = bytes,
            partial = bytes.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) },
            failure = DownloadTransferFailure.Io(failure.message),
        )
    }

    private fun state(
        source: DownloadSourceDescriptor,
        phase: DownloadTransferPhase,
        bytes: Long,
        partial: DownloadPartialDescriptor?,
    ) = DownloadTransferState(
        requestIdentity = source.requestIdentity,
        phase = phase,
        bytesTransferred = bytes,
        expectedBytes = source.expectedFileSize,
        partial = partial,
    )
}
