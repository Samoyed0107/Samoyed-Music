package com.wenking.samoyedmusic.feature.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

interface DownloadPartialFileAccess {
    @Throws(IOException::class)
    fun ensureParent(file: File)

    @Throws(IOException::class)
    fun exists(file: File): Boolean

    @Throws(IOException::class)
    fun length(file: File): Long

    @Throws(IOException::class)
    fun truncate(file: File)

    @Throws(IOException::class)
    fun delete(file: File)

    @Throws(IOException::class)
    fun openOutput(file: File, append: Boolean): OutputStream
}

object SystemDownloadPartialFileAccess : DownloadPartialFileAccess {
    override fun ensureParent(file: File) {
        file.parentFile?.toPath()?.let { parent -> Files.createDirectories(parent) }
    }

    override fun exists(file: File): Boolean = Files.exists(file.toPath())

    override fun length(file: File): Long = Files.size(file.toPath())

    override fun truncate(file: File) {
        FileOutputStream(file, false).use { }
    }

    override fun delete(file: File) {
        Files.deleteIfExists(file.toPath())
    }

    override fun openOutput(file: File, append: Boolean): OutputStream = FileOutputStream(file, append)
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
        require(extension.isNotBlank())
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

enum class DownloadTransferCommand {
    Continue,
    Pause,
    Cancel,
}

/** Thread-safe attempt control used to interrupt blocked transport reads. */
class DownloadTransferControl {
    private val requested = AtomicReference<DownloadTransferCommand?>(null)
    private val cancellationLock = Any()
    private var cancellationRegistration: (() -> Unit)? = null

    fun request(command: DownloadTransferCommand) {
        mark(command)?.invoke()
    }

    internal fun mark(command: DownloadTransferCommand): (() -> Unit)? {
        require(command != DownloadTransferCommand.Continue) { "Continue is not a stop request." }
        requested.updateAndGet { current ->
            when {
                current == DownloadTransferCommand.Cancel -> current
                command == DownloadTransferCommand.Cancel -> DownloadTransferCommand.Cancel
                current != null -> current
                else -> command
            }
        }
        return synchronized(cancellationLock) { cancellationRegistration }
    }

    internal fun requestedCommand(): DownloadTransferCommand? = requested.get()

    internal fun registerCancellation(action: () -> Unit) {
        val shouldCancelNow = synchronized(cancellationLock) {
            cancellationRegistration = action
            requested.get() != null
        }
        if (shouldCancelNow) action()
    }

    internal fun clearCancellation() {
        synchronized(cancellationLock) {
            cancellationRegistration = null
        }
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

/** One opened HTTP-like transfer response. The caller owns and closes it. */
class DownloadTransferResponse(
    val statusCode: Int,
    val input: InputStream,
    val contentLength: Long?,
    val contentRangeStart: Long?,
    val contentRangeEnd: Long? = null,
    val contentRangeTotal: Long? = null,
    private val cancelAction: () -> Unit = {},
    private val closeAction: () -> Unit = {},
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    fun cancel() {
        cancelAction()
        close()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            input.close()
        } finally {
            closeAction()
        }
    }
}

fun interface DownloadTransferTransport {
    @Throws(IOException::class)
    fun open(url: String, offset: Long): DownloadTransferResponse

    @Throws(IOException::class)
    fun openCancellable(
        url: String,
        offset: Long,
        control: DownloadTransferControl,
    ): DownloadTransferResponse = open(url, offset)
}

/**
 * Pure transfer core. It can be driven by a later platform/background owner without owning Android
 * lifecycle, MediaStore publication, Download membership, or Local membership.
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
    ): DownloadTransferResult = try {
        transferInternal(source, partialFile, recordedPartial, command, onProgress, control)
    } finally {
        control.clearCancellation()
    }

    private fun transferInternal(
        source: DownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor?,
        command: () -> DownloadTransferCommand,
        onProgress: (DownloadTransferState) -> Unit,
        control: DownloadTransferControl,
    ): DownloadTransferResult {
        try {
            fileAccess.ensureParent(partialFile)
        } catch (failure: IOException) {
            return ioFailure(source, partialFile, failure)
        } catch (failure: SecurityException) {
            return ioFailure(source, partialFile, failure)
        }

        if (source.sourceCandidates.isEmpty()) {
            return failed(source, 0L, null, DownloadTransferFailure.NoSourceCandidate)
        }

        var offset = try {
            compatibleOffset(source, partialFile, recordedPartial)
        } catch (failure: IOException) {
            return ioFailure(source, partialFile, failure)
        } catch (failure: SecurityException) {
            return ioFailure(source, partialFile, failure)
        }

        if (offset == 0L) {
            val staleLength = try {
                if (fileAccess.exists(partialFile)) fileAccess.length(partialFile) else 0L
            } catch (failure: IOException) {
                return ioFailure(source, partialFile, failure)
            } catch (failure: SecurityException) {
                return ioFailure(source, partialFile, failure)
            }
            if (staleLength != 0L) {
                truncateFailure(source, partialFile)?.let { return it }
            }
        }

        requestedCommand(control, command)?.let { requested ->
            return settleCommand(requested, source, partialFile, offset)
        }

        var opened = try {
            openAny(source.sourceCandidates, offset, control)
        } catch (failure: IOException) {
            requestedCommand(control, command)?.let { requested ->
                return settleCommand(requested, source, partialFile, offset)
            }
            return networkFailure(source, partialFile, failure)
        }

        if (offset > 0L && !opened.isValid206Range(offset, source.expectedFileSize)) {
            if (opened.statusCode == 200) {
                val truncateFailure = truncateFailure(source, partialFile)
                if (truncateFailure != null) {
                    closeQuietly(opened)
                    return truncateFailure
                }
                offset = 0L
            } else {
                closeQuietly(opened)
                truncateFailure(source, partialFile)?.let { return it }
                offset = 0L
                opened = try {
                    openAny(source.sourceCandidates, 0L, control)
                } catch (failure: IOException) {
                    requestedCommand(control, command)?.let { requested ->
                        return settleCommand(requested, source, partialFile, 0L)
                    }
                    return networkFailure(source, partialFile, failure)
                }
            }
        }

        if (!opened.isUsableAt(offset, source.expectedFileSize)) {
            closeQuietly(opened)
            val bytes = safeLength(partialFile, offset)
            return failed(
                source,
                bytes,
                bytes.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) },
                DownloadTransferFailure.InvalidRange(
                    "Unexpected transfer response status=${opened.statusCode} " +
                        "range=${opened.contentRangeStart}-${opened.contentRangeEnd}/${opened.contentRangeTotal} offset=$offset",
                ),
            )
        }

        val append = offset > 0L
        var transferred = offset
        var responseBytes = 0L
        var terminalCommand: DownloadTransferCommand? = null
        var sizeMismatch: DownloadTransferFailure.SizeMismatch? = null
        var networkReadFailure: IOException? = null
        var rangeFailure: DownloadTransferFailure.InvalidRange? = null
        val declaredRangeLength = opened.declaredRangeLength()
        val buffer = ByteArray(bufferSize)

        try {
            fileAccess.openOutput(partialFile, append).use { output ->
                while (true) {
                    val beforeReadCommand = requestedCommand(control, command)
                    if (beforeReadCommand != null) {
                        terminalCommand = beforeReadCommand
                        break
                    }

                    val count = try {
                        opened.input.read(buffer)
                    } catch (failure: IOException) {
                        val requested = requestedCommand(control, command)
                        if (requested != null) {
                            terminalCommand = requested
                        } else {
                            networkReadFailure = failure
                        }
                        break
                    }
                    if (count == -1) break

                    val afterReadCommand = requestedCommand(control, command)
                    if (afterReadCommand != null) {
                        terminalCommand = afterReadCommand
                        break
                    }

                    val nextResponseBytes = try {
                        Math.addExact(responseBytes, count.toLong())
                    } catch (_: ArithmeticException) {
                        rangeFailure = DownloadTransferFailure.InvalidRange("Response byte count overflow.")
                        break
                    }
                    if (declaredRangeLength != null && nextResponseBytes > declaredRangeLength) {
                        rangeFailure = DownloadTransferFailure.InvalidRange(
                            "Response body exceeds declared Content-Range length $declaredRangeLength.",
                        )
                        break
                    }

                    val nextTransferred = try {
                        Math.addExact(transferred, count.toLong())
                    } catch (_: ArithmeticException) {
                        return ioFailure(source, partialFile, IOException("Transfer byte count overflow."), transferred)
                    }

                    try {
                        output.write(buffer, 0, count)
                    } catch (failure: IOException) {
                        return ioFailure(source, partialFile, failure, transferred)
                    } catch (failure: SecurityException) {
                        return ioFailure(source, partialFile, failure, transferred)
                    }
                    responseBytes = nextResponseBytes
                    transferred = nextTransferred

                    val expected = source.expectedFileSize
                    if (expected != null && transferred > expected) {
                        sizeMismatch = DownloadTransferFailure.SizeMismatch(expected, transferred)
                        break
                    }

                    val afterWriteCommand = requestedCommand(control, command)
                    if (afterWriteCommand != null) {
                        terminalCommand = afterWriteCommand
                        break
                    }

                    onProgress(
                        state(
                            source,
                            DownloadTransferPhase.Downloading,
                            transferred,
                            DownloadPartialDescriptor.from(source, transferred),
                        ),
                    )
                }

                if (rangeFailure == null && networkReadFailure == null && terminalCommand == null &&
                    declaredRangeLength != null && responseBytes != declaredRangeLength
                ) {
                    rangeFailure = DownloadTransferFailure.InvalidRange(
                        "Response body length $responseBytes does not match declared Content-Range length $declaredRangeLength.",
                    )
                }

                try {
                    output.flush()
                } catch (failure: IOException) {
                    return ioFailure(source, partialFile, failure, transferred)
                } catch (failure: SecurityException) {
                    return ioFailure(source, partialFile, failure, transferred)
                }
            }
        } catch (failure: IOException) {
            return ioFailure(source, partialFile, failure, transferred)
        } catch (failure: SecurityException) {
            return ioFailure(source, partialFile, failure, transferred)
        } finally {
            closeQuietly(opened)
        }

        networkReadFailure?.let { return networkFailure(source, partialFile, it, transferred) }

        rangeFailure?.let { failure ->
            truncateFailure(source, partialFile)?.let { return it }
            return failed(source, 0L, null, failure)
        }

        sizeMismatch?.let { failure ->
            truncateFailure(source, partialFile)?.let { return it }
            return failed(source, 0L, null, failure)
        }

        terminalCommand?.let { return settleCommand(it, source, partialFile, transferred) }

        val actual = try {
            if (fileAccess.exists(partialFile)) fileAccess.length(partialFile) else 0L
        } catch (failure: IOException) {
            return ioFailure(source, partialFile, failure, transferred)
        } catch (failure: SecurityException) {
            return ioFailure(source, partialFile, failure, transferred)
        }

        val expected = source.expectedFileSize
        if (expected == null) {
            val partial = DownloadPartialDescriptor.from(source, actual)
            return DownloadTransferResult.AwaitingValidation(
                state(source, DownloadTransferPhase.AwaitingValidation, actual, partial),
            )
        }
        if (actual < expected) {
            return failed(
                source,
                actual,
                DownloadPartialDescriptor.from(source, actual),
                DownloadTransferFailure.PrematureEof(expected, actual),
            )
        }
        if (actual > expected) {
            truncateFailure(source, partialFile)?.let { return it }
            return failed(source, 0L, null, DownloadTransferFailure.SizeMismatch(expected, actual))
        }
        return DownloadTransferResult.BytesComplete(
            state(
                source,
                DownloadTransferPhase.BytesComplete,
                actual,
                DownloadPartialDescriptor.from(source, actual),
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

    @Throws(IOException::class)
    private fun openAny(
        candidates: List<String>,
        offset: Long,
        control: DownloadTransferControl,
    ): DownloadTransferResponse {
        var lastFailure: IOException? = null
        for (candidate in candidates) {
            try {
                val response = transport.openCancellable(candidate, offset, control)
                control.registerCancellation(response::cancel)
                return response
            } catch (failure: IOException) {
                if (control.requestedCommand() != null) throw failure
                lastFailure = failure
            }
        }
        throw lastFailure ?: IOException("No Download source candidate could be opened.")
    }

    private fun DownloadTransferResponse.isUsableAt(offset: Long, expected: Long?): Boolean = when {
        statusCode == 200 && offset == 0L -> true
        statusCode == 206 && isValid206Range(offset, expected) -> true
        else -> false
    }

    private fun DownloadTransferResponse.isValid206Range(offset: Long, expected: Long?): Boolean {
        if (statusCode != 206) return false
        val start = contentRangeStart ?: return false
        val end = contentRangeEnd ?: return false
        if (start != offset || end < start) return false
        val total = contentRangeTotal
        if (total != null && (total <= 0L || end >= total)) return false
        if (expected != null) {
            if (total != null && total != expected) return false
            if (end >= expected) return false
        }
        val declared = declaredRangeLength() ?: return false
        if (contentLength != null && contentLength != declared) return false
        return true
    }

    private fun DownloadTransferResponse.declaredRangeLength(): Long? {
        val start = contentRangeStart ?: return null
        val end = contentRangeEnd ?: return null
        if (end < start) return null
        return try {
            Math.addExact(Math.subtractExact(end, start), 1L)
        } catch (_: ArithmeticException) {
            null
        }
    }

    private fun requestedCommand(
        control: DownloadTransferControl,
        command: () -> DownloadTransferCommand,
    ): DownloadTransferCommand? = control.requestedCommand()
        ?: command().takeUnless { it == DownloadTransferCommand.Continue }

    private fun settleCommand(
        command: DownloadTransferCommand,
        source: DownloadSourceDescriptor,
        partialFile: File,
        bytes: Long,
    ): DownloadTransferResult = when (command) {
        DownloadTransferCommand.Cancel -> cancel(source, partialFile, bytes)
        DownloadTransferCommand.Pause -> pause(source, partialFile, bytes)
        DownloadTransferCommand.Continue -> error("Continue cannot settle a transfer.")
    }

    internal fun settleExternalCommand(
        source: DownloadSourceDescriptor,
        partialFile: File,
        command: DownloadTransferCommand,
        bytesHint: Long,
    ): DownloadTransferResult = settleCommand(command, source, partialFile, bytesHint)

    private fun pause(source: DownloadSourceDescriptor, partialFile: File, bytes: Long): DownloadTransferResult {
        val actual = try {
            if (fileAccess.exists(partialFile)) fileAccess.length(partialFile) else bytes
        } catch (failure: IOException) {
            return ioFailure(source, partialFile, failure, bytes)
        } catch (failure: SecurityException) {
            return ioFailure(source, partialFile, failure, bytes)
        }
        val partial = actual.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) }
        return DownloadTransferResult.Paused(state(source, DownloadTransferPhase.Paused, actual, partial))
    }

    private fun cancel(source: DownloadSourceDescriptor, partialFile: File, bytes: Long): DownloadTransferResult {
        try {
            if (fileAccess.exists(partialFile)) fileAccess.delete(partialFile)
            if (fileAccess.exists(partialFile)) {
                return ioFailure(source, partialFile, IOException("Partial cleanup did not remove the file."), bytes)
            }
        } catch (failure: IOException) {
            return ioFailure(source, partialFile, failure, bytes)
        } catch (failure: SecurityException) {
            return ioFailure(source, partialFile, failure, bytes)
        }
        return DownloadTransferResult.Cancelled(state(source, DownloadTransferPhase.Cancelled, bytes, null))
    }

    private fun networkFailure(
        source: DownloadSourceDescriptor,
        partialFile: File,
        failure: IOException,
        bytesHint: Long = 0L,
    ): DownloadTransferResult.Failed {
        val bytes = try {
            if (fileAccess.exists(partialFile)) fileAccess.length(partialFile) else bytesHint
        } catch (localFailure: IOException) {
            return ioFailure(source, partialFile, localFailure, bytesHint)
        } catch (localFailure: SecurityException) {
            return ioFailure(source, partialFile, localFailure, bytesHint)
        }
        val partial = bytes.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) }
        return DownloadTransferResult.Failed(
            state = state(source, DownloadTransferPhase.RetryableFailure, bytes, partial),
            failure = DownloadTransferFailure.Network(failure.message),
        )
    }

    private fun failed(
        source: DownloadSourceDescriptor,
        bytes: Long,
        partial: DownloadPartialDescriptor?,
        failure: DownloadTransferFailure,
    ): DownloadTransferResult.Failed = DownloadTransferResult.Failed(
        state = state(
            source,
            DownloadTransferPhase.RetryableFailure,
            bytes,
            partial,
        ),
        failure = failure,
    )

    private fun ioFailure(
        source: DownloadSourceDescriptor,
        partialFile: File,
        failure: Throwable,
        bytesHint: Long = 0L,
    ): DownloadTransferResult.Failed {
        val bytes = safeLength(partialFile, bytesHint)
        val partial = bytes.takeIf { it > 0L }?.let { DownloadPartialDescriptor.from(source, it) }
        return failed(
            source,
            bytes,
            partial,
            DownloadTransferFailure.Io(failure.message),
        )
    }

    private fun truncateFailure(
        source: DownloadSourceDescriptor,
        partialFile: File,
    ): DownloadTransferResult.Failed? = try {
        fileAccess.truncate(partialFile)
        null
    } catch (failure: IOException) {
        ioFailure(source, partialFile, failure)
    } catch (failure: SecurityException) {
        ioFailure(source, partialFile, failure)
    }

    private fun safeLength(partialFile: File, fallback: Long): Long = try {
        if (fileAccess.exists(partialFile)) fileAccess.length(partialFile) else 0L
    } catch (_: IOException) {
        fallback
    } catch (_: SecurityException) {
        fallback
    }

    private fun closeQuietly(response: DownloadTransferResponse) {
        try {
            response.close()
        } catch (_: IOException) {
            // The transfer result already captures the authoritative operation failure.
        } catch (_: SecurityException) {
            // The transfer result already captures the authoritative operation failure.
        }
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
