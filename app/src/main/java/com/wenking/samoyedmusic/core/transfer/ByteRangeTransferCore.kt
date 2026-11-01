package com.wenking.samoyedmusic.core.transfer

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

interface ByteTransferFileAccess {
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

object SystemByteTransferFileAccess : ByteTransferFileAccess {
    override fun ensureParent(file: File) {
        file.parentFile?.toPath()?.let(Files::createDirectories)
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

enum class ByteTransferCommand {
    Continue,
    Pause,
    Cancel,
}

/** Thread-safe control for one physical byte-transfer attempt. */
class ByteTransferControl {
    private val requested = AtomicReference<ByteTransferCommand?>(null)
    private val cancellationLock = Any()
    private var cancellationRegistration: (() -> Unit)? = null

    fun request(command: ByteTransferCommand) {
        mark(command)?.invoke()
    }

    internal fun mark(command: ByteTransferCommand): (() -> Unit)? {
        require(command != ByteTransferCommand.Continue) { "Continue is not a stop request." }
        requested.updateAndGet { current ->
            when {
                current == ByteTransferCommand.Cancel -> current
                command == ByteTransferCommand.Cancel -> ByteTransferCommand.Cancel
                current != null -> current
                else -> command
            }
        }
        return synchronized(cancellationLock) { cancellationRegistration }
    }

    internal fun requestedCommand(): ByteTransferCommand? = requested.get()

    internal fun registerCancellation(action: () -> Unit) {
        val cancelNow = synchronized(cancellationLock) {
            cancellationRegistration = action
            requested.get() != null
        }
        if (cancelNow) action()
    }

    internal fun clearCancellation() {
        synchronized(cancellationLock) {
            cancellationRegistration = null
        }
    }
}

data class ByteTransferProgress(
    val bytesTransferred: Long,
    val expectedTotalBytes: Long?,
) {
    val fraction: Double?
        get() = expectedTotalBytes
            ?.takeIf { it > 0L }
            ?.let { expected -> (bytesTransferred.toDouble() / expected.toDouble()).coerceIn(0.0, 1.0) }
}

enum class ByteTransferNetworkStage {
    Open,
    Read,
}

sealed interface ByteTransferFailure {
    data class Network(
        val detail: String? = null,
        val stage: ByteTransferNetworkStage,
    ) : ByteTransferFailure

    data class PrematureEof(val expected: Long, val actual: Long) : ByteTransferFailure
    data class SizeMismatch(val expected: Long, val actual: Long) : ByteTransferFailure
    data class InvalidRange(val detail: String) : ByteTransferFailure
    data class Io(val detail: String? = null) : ByteTransferFailure
}

sealed interface ByteTransferOutcome {
    val bytesTransferred: Long
    val expectedTotalBytes: Long?

    data class Complete(
        override val bytesTransferred: Long,
        override val expectedTotalBytes: Long,
    ) : ByteTransferOutcome

    data class AwaitingValidation(
        override val bytesTransferred: Long,
        override val expectedTotalBytes: Long? = null,
    ) : ByteTransferOutcome

    data class Paused(
        override val bytesTransferred: Long,
        override val expectedTotalBytes: Long?,
    ) : ByteTransferOutcome

    data class Cancelled(
        override val bytesTransferred: Long,
        override val expectedTotalBytes: Long?,
    ) : ByteTransferOutcome

    data class Failed(
        override val bytesTransferred: Long,
        override val expectedTotalBytes: Long?,
        val failure: ByteTransferFailure,
    ) : ByteTransferOutcome
}

/**
 * One opened HTTP-like response.
 *
 * The transfer owner is the only thread allowed to close [input]/the response. [cancel] only
 * signals the transport to abort a blocking I/O operation; the transfer loop then unwinds and
 * closes the response from its owning thread. This avoids racing Okio reads with a foreign-thread
 * ResponseBody/InputStream close.
 */
class ByteRangeTransferResponse(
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

fun interface ByteRangeTransferTransport {
    @Throws(IOException::class)
    fun open(url: String, startByte: Long): ByteRangeTransferResponse

    @Throws(IOException::class)
    fun openCancellable(
        url: String,
        startByte: Long,
        control: ByteTransferControl,
    ): ByteRangeTransferResponse = open(url, startByte)
}

internal object ByteRangeResponseValidator {
    fun isUsable(response: ByteRangeTransferResponse, startByte: Long, expectedTotalBytes: Long?): Boolean = when {
        response.statusCode == 200 && startByte == 0L ->
            expectedTotalBytes == null || response.contentLength == null || response.contentLength == expectedTotalBytes
        response.statusCode == 206 -> isValid206(response, startByte, expectedTotalBytes)
        else -> false
    }

    fun isValid206(response: ByteRangeTransferResponse, startByte: Long, expectedTotalBytes: Long?): Boolean {
        if (response.statusCode != 206) return false
        val start = response.contentRangeStart ?: return false
        val end = response.contentRangeEnd ?: return false
        if (start != startByte || end < start) return false
        val total = response.contentRangeTotal
        if (total != null && (total <= 0L || end >= total)) return false
        if (expectedTotalBytes != null) {
            if (total != null && total != expectedTotalBytes) return false
            if (end >= expectedTotalBytes) return false
        }
        val declared = declaredRangeLength(response) ?: return false
        if (response.contentLength != null && response.contentLength != declared) return false
        return true
    }

    fun declaredRangeLength(response: ByteRangeTransferResponse): Long? {
        val start = response.contentRangeStart ?: return null
        val end = response.contentRangeEnd ?: return null
        if (end < start) return null
        return try {
            Math.addExact(Math.subtractExact(end, start), 1L)
        } catch (_: ArithmeticException) {
            null
        }
    }
}

/**
 * Media-neutral byte/range mechanism for one admitted source candidate.
 * It does not resolve sources, choose candidates, or own durable product state.
 */
class ByteRangeTransferEngine(
    private val transport: ByteRangeTransferTransport,
    private val bufferSize: Int = DEFAULT_BUFFER_SIZE,
    private val fileAccess: ByteTransferFileAccess = SystemByteTransferFileAccess,
) {
    init {
        require(bufferSize > 0) { "Byte transfer buffer must be positive." }
    }

    fun transfer(
        sourceUrl: String,
        destination: File,
        startByte: Long,
        expectedTotalBytes: Long?,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (ByteTransferProgress) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): ByteTransferOutcome = try {
        transferInternal(sourceUrl, destination, startByte, expectedTotalBytes, command, onProgress, control)
    } finally {
        control.clearCancellation()
    }

    private fun transferInternal(
        sourceUrl: String,
        destination: File,
        requestedStartByte: Long,
        expectedTotalBytes: Long?,
        command: () -> ByteTransferCommand,
        onProgress: (ByteTransferProgress) -> Unit,
        control: ByteTransferControl,
    ): ByteTransferOutcome {
        require(sourceUrl.isNotBlank()) { "Transfer source URL must not be blank." }
        require(requestedStartByte >= 0L) { "Transfer start byte must be non-negative." }
        require(expectedTotalBytes == null || expectedTotalBytes >= 0L) { "Expected total bytes must be non-negative." }

        val initialCommand = requestedCommand(control, command)
        if (initialCommand == ByteTransferCommand.Cancel) {
            return ByteTransferOutcome.Cancelled(0L, expectedTotalBytes)
        }

        try {
            fileAccess.ensureParent(destination)
        } catch (failure: IOException) {
            return ioFailure(destination, expectedTotalBytes, failure)
        } catch (failure: SecurityException) {
            return ioFailure(destination, expectedTotalBytes, failure)
        }

        var startByte = try {
            normalizedStartByte(destination, requestedStartByte)
        } catch (failure: IOException) {
            return ioFailure(destination, expectedTotalBytes, failure)
        } catch (failure: SecurityException) {
            return ioFailure(destination, expectedTotalBytes, failure)
        }

        (control.requestedCommand() ?: initialCommand)?.let { requested ->
            return settleCommand(destination, requested, startByte, expectedTotalBytes)
        }

        var opened = openResponse(sourceUrl, destination, startByte, expectedTotalBytes, control, command)
            ?: return settleRequestedAfterOpenFailure(destination, startByte, expectedTotalBytes, control, command)
        if (opened is OpenResult.Failure) return opened.outcome
        var response = (opened as OpenResult.Success).response

        if (startByte > 0L && !ByteRangeResponseValidator.isValid206(response, startByte, expectedTotalBytes)) {
            if (response.statusCode == 200) {
                truncateFailure(destination, expectedTotalBytes)?.let {
                    closeQuietly(response)
                    return it
                }
                startByte = 0L
            } else {
                closeQuietly(response)
                truncateFailure(destination, expectedTotalBytes)?.let { return it }
                startByte = 0L
                opened = openResponse(sourceUrl, destination, 0L, expectedTotalBytes, control, command)
                    ?: return settleRequestedAfterOpenFailure(destination, 0L, expectedTotalBytes, control, command)
                if (opened is OpenResult.Failure) return opened.outcome
                response = (opened as OpenResult.Success).response
            }
        }

        if (!ByteRangeResponseValidator.isUsable(response, startByte, expectedTotalBytes)) {
            closeQuietly(response)
            val bytes = safeLength(destination, startByte)
            return ByteTransferOutcome.Failed(
                bytesTransferred = bytes,
                expectedTotalBytes = expectedTotalBytes,
                failure = ByteTransferFailure.InvalidRange(
                    "Unexpected transfer response status=${response.statusCode} " +
                        "range=${response.contentRangeStart}-${response.contentRangeEnd}/${response.contentRangeTotal} start=$startByte",
                ),
            )
        }

        val append = startByte > 0L
        var transferred = startByte
        var responseBytes = 0L
        var terminalCommand: ByteTransferCommand? = null
        var sizeMismatch: ByteTransferFailure.SizeMismatch? = null
        var networkReadFailure: IOException? = null
        var rangeFailure: ByteTransferFailure.InvalidRange? = null
        val declaredRangeLength = ByteRangeResponseValidator.declaredRangeLength(response)
        val buffer = ByteArray(bufferSize)

        try {
            fileAccess.openOutput(destination, append).use { output ->
                while (true) {
                    val beforeRead = requestedCommand(control, command)
                    if (beforeRead != null) {
                        terminalCommand = beforeRead
                        break
                    }

                    val count = try {
                        response.input.read(buffer)
                    } catch (failure: IOException) {
                        val requested = requestedCommand(control, command)
                        if (requested != null) terminalCommand = requested else networkReadFailure = failure
                        break
                    }
                    if (count == -1) break

                    val afterRead = requestedCommand(control, command)
                    if (afterRead != null) {
                        terminalCommand = afterRead
                        break
                    }

                    val nextResponseBytes = try {
                        Math.addExact(responseBytes, count.toLong())
                    } catch (_: ArithmeticException) {
                        rangeFailure = ByteTransferFailure.InvalidRange("Response byte count overflow.")
                        break
                    }
                    if (declaredRangeLength != null && nextResponseBytes > declaredRangeLength) {
                        rangeFailure = ByteTransferFailure.InvalidRange(
                            "Response body exceeds declared Content-Range length $declaredRangeLength.",
                        )
                        break
                    }

                    val nextTransferred = try {
                        Math.addExact(transferred, count.toLong())
                    } catch (_: ArithmeticException) {
                        return ioFailure(destination, expectedTotalBytes, IOException("Transfer byte count overflow."), transferred)
                    }

                    try {
                        output.write(buffer, 0, count)
                    } catch (failure: IOException) {
                        return ioFailure(destination, expectedTotalBytes, failure, transferred)
                    } catch (failure: SecurityException) {
                        return ioFailure(destination, expectedTotalBytes, failure, transferred)
                    }
                    responseBytes = nextResponseBytes
                    transferred = nextTransferred

                    if (expectedTotalBytes != null && transferred > expectedTotalBytes) {
                        sizeMismatch = ByteTransferFailure.SizeMismatch(expectedTotalBytes, transferred)
                        break
                    }

                    val afterWrite = requestedCommand(control, command)
                    if (afterWrite != null) {
                        terminalCommand = afterWrite
                        break
                    }

                    onProgress(ByteTransferProgress(transferred, expectedTotalBytes))
                }

                if (rangeFailure == null && networkReadFailure == null && terminalCommand == null &&
                    declaredRangeLength != null && responseBytes != declaredRangeLength
                ) {
                    rangeFailure = ByteTransferFailure.InvalidRange(
                        "Response body length $responseBytes does not match declared Content-Range length $declaredRangeLength.",
                    )
                }

                try {
                    output.flush()
                } catch (failure: IOException) {
                    return ioFailure(destination, expectedTotalBytes, failure, transferred)
                } catch (failure: SecurityException) {
                    return ioFailure(destination, expectedTotalBytes, failure, transferred)
                }
            }
        } catch (failure: IOException) {
            return ioFailure(destination, expectedTotalBytes, failure, transferred)
        } catch (failure: SecurityException) {
            return ioFailure(destination, expectedTotalBytes, failure, transferred)
        } finally {
            closeQuietly(response)
        }

        networkReadFailure?.let { failure ->
            return networkFailure(
                destination = destination,
                expectedTotalBytes = expectedTotalBytes,
                failure = failure,
                stage = ByteTransferNetworkStage.Read,
                bytesHint = transferred,
            )
        }

        rangeFailure?.let { failure ->
            truncateFailure(destination, expectedTotalBytes)?.let { return it }
            return ByteTransferOutcome.Failed(0L, expectedTotalBytes, failure)
        }

        sizeMismatch?.let { failure ->
            truncateFailure(destination, expectedTotalBytes)?.let { return it }
            return ByteTransferOutcome.Failed(0L, expectedTotalBytes, failure)
        }

        terminalCommand?.let { return settleCommand(destination, it, transferred, expectedTotalBytes) }

        val actual = try {
            if (fileAccess.exists(destination)) fileAccess.length(destination) else 0L
        } catch (failure: IOException) {
            return ioFailure(destination, expectedTotalBytes, failure, transferred)
        } catch (failure: SecurityException) {
            return ioFailure(destination, expectedTotalBytes, failure, transferred)
        }

        if (expectedTotalBytes == null) return ByteTransferOutcome.AwaitingValidation(actual)
        if (actual < expectedTotalBytes) {
            return ByteTransferOutcome.Failed(
                actual,
                expectedTotalBytes,
                ByteTransferFailure.PrematureEof(expectedTotalBytes, actual),
            )
        }
        if (actual > expectedTotalBytes) {
            truncateFailure(destination, expectedTotalBytes)?.let { return it }
            return ByteTransferOutcome.Failed(
                0L,
                expectedTotalBytes,
                ByteTransferFailure.SizeMismatch(expectedTotalBytes, actual),
            )
        }
        return ByteTransferOutcome.Complete(actual, expectedTotalBytes)
    }

    private fun normalizedStartByte(destination: File, requested: Long): Long {
        val exists = fileAccess.exists(destination)
        val actual = if (exists) fileAccess.length(destination) else 0L
        val accepted = requested > 0L && exists && actual == requested
        if (accepted) return requested
        if (actual != 0L) fileAccess.truncate(destination)
        return 0L
    }

    private sealed interface OpenResult {
        data class Success(val response: ByteRangeTransferResponse) : OpenResult
        data class Failure(val outcome: ByteTransferOutcome.Failed) : OpenResult
    }

    private fun openResponse(
        sourceUrl: String,
        destination: File,
        startByte: Long,
        expectedTotalBytes: Long?,
        control: ByteTransferControl,
        command: () -> ByteTransferCommand,
    ): OpenResult? = try {
        val response = transport.openCancellable(sourceUrl, startByte, control)
        control.registerCancellation(response::cancel)
        OpenResult.Success(response)
    } catch (failure: IOException) {
        if (requestedCommand(control, command) != null) {
            null
        } else {
            OpenResult.Failure(
                networkFailure(
                    destination = destination,
                    expectedTotalBytes = expectedTotalBytes,
                    failure = failure,
                    stage = ByteTransferNetworkStage.Open,
                    bytesHint = startByte,
                ),
            )
        }
    }

    private fun settleRequestedAfterOpenFailure(
        destination: File,
        bytesHint: Long,
        expectedTotalBytes: Long?,
        control: ByteTransferControl,
        command: () -> ByteTransferCommand,
    ): ByteTransferOutcome {
        val requested = requestedCommand(control, command)
            ?: return networkFailure(
                destination = destination,
                expectedTotalBytes = expectedTotalBytes,
                failure = IOException("Transfer source could not be opened."),
                stage = ByteTransferNetworkStage.Open,
                bytesHint = bytesHint,
            )
        return settleCommand(destination, requested, bytesHint, expectedTotalBytes)
    }

    private fun requestedCommand(
        control: ByteTransferControl,
        command: () -> ByteTransferCommand,
    ): ByteTransferCommand? = control.requestedCommand()
        ?: command().takeUnless { it == ByteTransferCommand.Continue }

    internal fun settleExternalCommand(
        destination: File,
        command: ByteTransferCommand,
        bytesHint: Long,
        expectedTotalBytes: Long?,
    ): ByteTransferOutcome = settleCommand(destination, command, bytesHint, expectedTotalBytes)

    private fun settleCommand(
        destination: File,
        command: ByteTransferCommand,
        bytes: Long,
        expectedTotalBytes: Long?,
    ): ByteTransferOutcome = when (command) {
        ByteTransferCommand.Cancel -> cancel(bytes, expectedTotalBytes)
        ByteTransferCommand.Pause -> pause(destination, bytes, expectedTotalBytes)
        ByteTransferCommand.Continue -> error("Continue cannot settle a transfer.")
    }

    private fun pause(destination: File, bytes: Long, expectedTotalBytes: Long?): ByteTransferOutcome {
        val actual = try {
            if (fileAccess.exists(destination)) fileAccess.length(destination) else bytes
        } catch (failure: IOException) {
            return ioFailure(destination, expectedTotalBytes, failure, bytes)
        } catch (failure: SecurityException) {
            return ioFailure(destination, expectedTotalBytes, failure, bytes)
        }
        return ByteTransferOutcome.Paused(actual, expectedTotalBytes)
    }

    private fun cancel(bytes: Long, expectedTotalBytes: Long?): ByteTransferOutcome =
        ByteTransferOutcome.Cancelled(bytes, expectedTotalBytes)

    private fun networkFailure(
        destination: File,
        expectedTotalBytes: Long?,
        failure: IOException,
        stage: ByteTransferNetworkStage,
        bytesHint: Long,
    ): ByteTransferOutcome.Failed {
        val bytes = try {
            if (fileAccess.exists(destination)) fileAccess.length(destination) else bytesHint
        } catch (localFailure: IOException) {
            return ioFailure(destination, expectedTotalBytes, localFailure, bytesHint)
        } catch (localFailure: SecurityException) {
            return ioFailure(destination, expectedTotalBytes, localFailure, bytesHint)
        }
        return ByteTransferOutcome.Failed(
            bytesTransferred = bytes,
            expectedTotalBytes = expectedTotalBytes,
            failure = ByteTransferFailure.Network(failure.message, stage),
        )
    }

    private fun ioFailure(
        destination: File,
        expectedTotalBytes: Long?,
        failure: Throwable,
        bytesHint: Long = 0L,
    ): ByteTransferOutcome.Failed = ByteTransferOutcome.Failed(
        bytesTransferred = safeLength(destination, bytesHint),
        expectedTotalBytes = expectedTotalBytes,
        failure = ByteTransferFailure.Io(failure.message),
    )

    private fun truncateFailure(
        destination: File,
        expectedTotalBytes: Long?,
    ): ByteTransferOutcome.Failed? = try {
        fileAccess.truncate(destination)
        null
    } catch (failure: IOException) {
        ioFailure(destination, expectedTotalBytes, failure)
    } catch (failure: SecurityException) {
        ioFailure(destination, expectedTotalBytes, failure)
    }

    private fun safeLength(destination: File, fallback: Long): Long = try {
        if (fileAccess.exists(destination)) fileAccess.length(destination) else 0L
    } catch (_: IOException) {
        fallback
    } catch (_: SecurityException) {
        fallback
    }

    private fun closeQuietly(response: ByteRangeTransferResponse) {
        try {
            response.close()
        } catch (_: IOException) {
            // The authoritative transfer outcome is already determined.
        } catch (_: SecurityException) {
            // The authoritative transfer outcome is already determined.
        }
    }
}
