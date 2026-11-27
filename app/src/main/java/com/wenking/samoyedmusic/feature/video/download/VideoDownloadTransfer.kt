package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferEngine
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.ByteTransferControl
import com.wenking.samoyedmusic.core.transfer.ByteTransferFailure
import com.wenking.samoyedmusic.core.transfer.ByteTransferFileAccess
import com.wenking.samoyedmusic.core.transfer.ByteTransferNetworkStage
import com.wenking.samoyedmusic.core.transfer.ByteTransferOutcome
import com.wenking.samoyedmusic.core.transfer.OkHttpByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.SystemByteTransferFileAccess
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.util.Locale

class VideoDownloadTransferEngine(
    private val transport: ByteRangeTransferTransport = OkHttpByteRangeTransferTransport(),
    private val bufferSize: Int = DEFAULT_BUFFER_SIZE,
    private val fileAccess: ByteTransferFileAccess = SystemByteTransferFileAccess,
) {
    init {
        require(bufferSize > 0)
    }

    fun transfer(
        source: VideoDownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: VideoDownloadPartialDescriptor? = null,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (VideoDownloadTransferState) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): VideoDownloadTransferResult {
        if (source.sourceCandidates.isEmpty()) {
            return failed(source, 0L, null, VideoDownloadTransferFailure.NoSourceCandidate)
        }

        val preflightCommand = control.requestedCommand() ?: command()
        if (preflightCommand == ByteTransferCommand.Cancel) {
            val neutral = ByteRangeTransferEngine(transport, bufferSize, fileAccess)
            val outcome = neutral.settleExternalCommand(
                destination = partialFile,
                command = preflightCommand,
                bytesHint = 0L,
                expectedTotalBytes = source.expectedTotalBytes,
            )
            return mapOutcome(source, partialFile, outcome)
        }

        if (preflightCommand != ByteTransferCommand.Pause &&
            !runCatching { source.isCurrentAuthority() }.getOrDefault(false)
        ) {
            return failed(source, safeLength(partialFile), recordedPartial,
                VideoDownloadTransferFailure.Network("Video source authority is no longer current."))
        }

        val authorizedTransport = object : ByteRangeTransferTransport {
            private fun checkAuthority() {
                if (!runCatching { source.isCurrentAuthority() }.getOrDefault(false)) {
                    throw IOException("Video source authority is no longer current.")
                }
            }
            override fun open(url: String, startByte: Long): ByteRangeTransferResponse {
                checkAuthority()
                return guarded(transport.open(url, startByte))
            }
            override fun openCancellable(url: String, startByte: Long, control: ByteTransferControl): ByteRangeTransferResponse {
                checkAuthority()
                return guarded(transport.openCancellable(url, startByte, control))
            }
            private fun guarded(response: ByteRangeTransferResponse): ByteRangeTransferResponse =
                ByteRangeTransferResponse(
                    statusCode = response.statusCode,
                    input = object : FilterInputStream(response.input) {
                        override fun read(): Int {
                            checkAuthority()
                            return super.read().also { checkAuthority() }
                        }
                        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                            checkAuthority()
                            return `in`.read(bytes, offset, length).also { checkAuthority() }
                        }
                        // The response owns stream close and its transport cleanup together.
                        override fun close() = Unit
                    },
                    contentLength = response.contentLength,
                    contentRangeStart = response.contentRangeStart,
                    contentRangeEnd = response.contentRangeEnd,
                    contentRangeTotal = response.contentRangeTotal,
                    cancelAction = response::cancel,
                    closeAction = response::close,
                )
        }

        val compatibleStart = try {
            prepareCompatibleOffset(source, partialFile, recordedPartial)
        } catch (failure: IOException) {
            return failed(source, 0L, null, VideoDownloadTransferFailure.Io(failure.message))
        } catch (failure: SecurityException) {
            return failed(source, 0L, null, VideoDownloadTransferFailure.Io(failure.message))
        }
        if (preflightCommand == ByteTransferCommand.Pause) {
            val neutral = ByteRangeTransferEngine(transport, bufferSize, fileAccess)
            val outcome = neutral.settleExternalCommand(
                destination = partialFile,
                command = preflightCommand,
                bytesHint = compatibleStart,
                expectedTotalBytes = source.expectedTotalBytes,
            )
            return mapOutcome(source, partialFile, outcome)
        }

        var startByte = compatibleStart
        var lastOpenFailure: ByteTransferOutcome.Failed? = null

        for (candidate in source.sourceCandidates) {
            var discoveredTotalBytes: Long? = null
            val capturingTransport = object : ByteRangeTransferTransport {
                override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
                    capture(authorizedTransport.open(url, startByte))

                override fun openCancellable(
                    url: String,
                    startByte: Long,
                    control: ByteTransferControl,
                ): ByteRangeTransferResponse = capture(authorizedTransport.openCancellable(url, startByte, control))

                private fun capture(response: ByteRangeTransferResponse): ByteRangeTransferResponse {
                    if (source.expectedTotalBytes == null) {
                        discoveredTotalBytes = when {
                            response.statusCode == 200 -> response.contentLength?.takeIf { it > 0L }
                            response.statusCode == 206 -> response.contentRangeTotal?.takeIf { it > 0L }
                            else -> null
                        }
                    }
                    return response
                }
            }
            val guard = ResumeGuardingTransport(capturingTransport, source.expectedTotalBytes)
            val neutral = ByteRangeTransferEngine(guard, bufferSize, fileAccess)
            var outcome = neutral.transfer(
                sourceUrl = candidate,
                destination = partialFile,
                startByte = startByte,
                expectedTotalBytes = source.expectedTotalBytes,
                command = command,
                onProgress = { progress ->
                    onProgress(
                        VideoDownloadTransferState(
                            identity = source.identity,
                            bytesTransferred = progress.bytesTransferred,
                            expectedBytes = progress.expectedTotalBytes,
                            partial = VideoDownloadPartialDescriptor.from(source, progress.bytesTransferred),
                        ),
                    )
                },
                control = control,
            )

            if (startByte > 0L && guard.rejectedResume) {
                if (!discardPartial(partialFile)) {
                    return failed(source, safeLength(partialFile), null, VideoDownloadTransferFailure.Io("Unable to discard incompatible Video partial."))
                }
                startByte = 0L
                discoveredTotalBytes = null
                outcome = ByteRangeTransferEngine(capturingTransport, bufferSize, fileAccess).transfer(
                    sourceUrl = candidate,
                    destination = partialFile,
                    startByte = 0L,
                    expectedTotalBytes = source.expectedTotalBytes,
                    command = command,
                    onProgress = { progress ->
                        onProgress(
                            VideoDownloadTransferState(
                                identity = source.identity,
                                bytesTransferred = progress.bytesTransferred,
                                expectedBytes = progress.expectedTotalBytes,
                                partial = VideoDownloadPartialDescriptor.from(source, progress.bytesTransferred),
                            ),
                        )
                    },
                    control = control,
                )
            }

            if (outcome is ByteTransferOutcome.AwaitingValidation && source.expectedTotalBytes == null) {
                val expected = discoveredTotalBytes
                if (expected != null && expected > 0L) {
                    return when {
                        outcome.bytesTransferred == expected -> {
                            val resolvedIdentity = source.identity.copy(expectedTotalBytes = expected)
                            val checkpoint = VideoDownloadPartialDescriptor(resolvedIdentity, expected, expected)
                            VideoDownloadTransferResult.BytesComplete(
                                VideoDownloadTransferState(
                                    identity = resolvedIdentity,
                                    bytesTransferred = expected,
                                    expectedBytes = expected,
                                    partial = checkpoint,
                                ),
                            )
                        }
                        outcome.bytesTransferred < expected -> {
                            val bytes = safeLength(partialFile).takeIf { it > 0L } ?: outcome.bytesTransferred
                            failed(
                                source,
                                bytes,
                                bytes.takeIf { it > 0L }?.let { VideoDownloadPartialDescriptor.from(source, it) },
                                VideoDownloadTransferFailure.PrematureEof(expected, outcome.bytesTransferred),
                            )
                        }
                        else -> {
                            discardPartial(partialFile)
                            failed(
                                source,
                                0L,
                                null,
                                VideoDownloadTransferFailure.SizeMismatch(expected, outcome.bytesTransferred),
                            )
                        }
                    }
                }
            }

            val networkFailure = (outcome as? ByteTransferOutcome.Failed)?.failure as? ByteTransferFailure.Network
            if (networkFailure?.stage == ByteTransferNetworkStage.Open && control.requestedCommand() == null) {
                lastOpenFailure = outcome as ByteTransferOutcome.Failed
                startByte = outcome.bytesTransferred
                continue
            }
            return mapOutcome(source, partialFile, outcome)
        }

        return mapOutcome(
            source,
            partialFile,
            lastOpenFailure ?: ByteTransferOutcome.Failed(
                bytesTransferred = startByte,
                expectedTotalBytes = source.expectedTotalBytes,
                failure = ByteTransferFailure.Network("No Video source candidate could be opened.", ByteTransferNetworkStage.Open),
            ),
        )
    }

    @Throws(IOException::class, SecurityException::class)
    private fun prepareCompatibleOffset(
        source: VideoDownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: VideoDownloadPartialDescriptor?,
    ): Long {
        val exists = fileAccess.exists(partialFile)
        if (!exists) return 0L

        val actual = fileAccess.length(partialFile)
        val compatible = recordedPartial != null &&
            actual == recordedPartial.bytesStored &&
            recordedPartial.isCompatibleWith(source)
        if (compatible) return actual

        if (!discardPartial(partialFile)) {
            throw IOException("Unable to discard incompatible Video partial.")
        }
        return 0L
    }

    private fun discardPartial(file: File): Boolean = try {
        if (fileAccess.exists(file)) fileAccess.delete(file)
        !fileAccess.exists(file)
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun mapOutcome(
        source: VideoDownloadSourceDescriptor,
        partialFile: File,
        outcome: ByteTransferOutcome,
    ): VideoDownloadTransferResult = when (outcome) {
        is ByteTransferOutcome.Complete -> VideoDownloadTransferResult.BytesComplete(state(source, outcome.bytesTransferred))
        is ByteTransferOutcome.AwaitingValidation -> VideoDownloadTransferResult.AwaitingValidation(state(source, outcome.bytesTransferred))
        is ByteTransferOutcome.Paused -> VideoDownloadTransferResult.Paused(state(source, outcome.bytesTransferred))
        is ByteTransferOutcome.Cancelled -> VideoDownloadTransferResult.Cancelled(state(source, outcome.bytesTransferred))
        is ByteTransferOutcome.Failed -> {
            val failure = when (val cause = outcome.failure) {
                is ByteTransferFailure.Network -> VideoDownloadTransferFailure.Network(cause.detail)
                is ByteTransferFailure.InvalidRange -> VideoDownloadTransferFailure.InvalidRange(cause.detail)
                is ByteTransferFailure.PrematureEof -> VideoDownloadTransferFailure.PrematureEof(cause.expected, cause.actual)
                is ByteTransferFailure.SizeMismatch -> VideoDownloadTransferFailure.SizeMismatch(cause.expected, cause.actual)
                is ByteTransferFailure.Io -> VideoDownloadTransferFailure.Io(cause.detail)
            }
            val bytes = safeLength(partialFile).takeIf { it > 0L } ?: outcome.bytesTransferred
            failed(
                source,
                bytes,
                bytes.takeIf { it > 0L }?.let { VideoDownloadPartialDescriptor.from(source, it) },
                failure,
            )
        }
    }

    private fun state(source: VideoDownloadSourceDescriptor, bytes: Long) = VideoDownloadTransferState(
        identity = source.identity,
        bytesTransferred = bytes,
        expectedBytes = source.expectedTotalBytes,
        partial = bytes.takeIf { it > 0L }?.let { VideoDownloadPartialDescriptor.from(source, it) },
    )

    private fun failed(
        source: VideoDownloadSourceDescriptor,
        bytes: Long,
        partial: VideoDownloadPartialDescriptor?,
        failure: VideoDownloadTransferFailure,
    ) = VideoDownloadTransferResult.Failed(
        VideoDownloadTransferState(source.identity, bytes, source.expectedTotalBytes, partial),
        failure,
    )

    private fun safeLength(file: File): Long = try {
        if (fileAccess.exists(file)) fileAccess.length(file) else 0L
    } catch (_: IOException) {
        0L
    } catch (_: SecurityException) {
        0L
    }

    private class ResumeGuardingTransport(
        private val delegate: ByteRangeTransferTransport,
        private val expectedTotalBytes: Long?,
    ) : ByteRangeTransferTransport {
        var rejectedResume: Boolean = false
            private set

        override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
            validate(delegate.open(url, startByte), startByte)

        override fun openCancellable(
            url: String,
            startByte: Long,
            control: ByteTransferControl,
        ): ByteRangeTransferResponse = validate(delegate.openCancellable(url, startByte, control), startByte)

        private fun validate(response: ByteRangeTransferResponse, startByte: Long): ByteRangeTransferResponse {
            if (startByte == 0L || validResume(response, startByte, expectedTotalBytes)) return response
            rejectedResume = true
            runCatching { response.close() }
            throw IOException("Video resume source is incompatible with the verified partial.")
        }
    }

    private companion object {
        fun validResume(response: ByteRangeTransferResponse, startByte: Long, expectedTotalBytes: Long?): Boolean {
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
            val declared = try {
                Math.addExact(Math.subtractExact(end, start), 1L)
            } catch (_: ArithmeticException) {
                return false
            }
            if (response.contentLength != null && response.contentLength != declared) return false
            return true
        }
    }
}

sealed interface VideoDownloadTransferAttemptResult {
    data class Transfer(val result: VideoDownloadTransferResult) : VideoDownloadTransferAttemptResult
    data class SourceFailure(val failure: VideoSourceResolutionFailure) : VideoDownloadTransferAttemptResult
    data class InvalidResolvedSource(val detail: String) : VideoDownloadTransferAttemptResult
    data object Superseded : VideoDownloadTransferAttemptResult
}

internal sealed interface VideoDownloadResolvedDescriptorResult {
    data class Success(val source: VideoDownloadSourceDescriptor) : VideoDownloadResolvedDescriptorResult
    data class SourceFailure(val failure: VideoSourceResolutionFailure) : VideoDownloadResolvedDescriptorResult
    data class InvalidResolvedSource(val detail: String) : VideoDownloadResolvedDescriptorResult
}

/** Source URLs are resolved anew for each invocation and never become durable state. */
internal class VideoDownloadTransferRuntime(
    private val sourceRepository: VideoSourceRepository,
    private val transferEngine: VideoDownloadTransferEngine,
) {
    internal suspend fun resolveDescriptor(rendition: VideoRendition): VideoDownloadResolvedDescriptorResult =
        when (val resolved = sourceRepository.resolve(rendition)) {
            is VideoSourceResolutionResult.Failure -> VideoDownloadResolvedDescriptorResult.SourceFailure(resolved.reason)
            is VideoSourceResolutionResult.Success -> {
                val source = resolved.source
                if (source.videoRef != rendition.videoRef || source.rendition != rendition) {
                    VideoDownloadResolvedDescriptorResult.InvalidResolvedSource(
                        "Resolved source identity does not match requested rendition.",
                    )
                } else {
                    val expected = source.expectedFileSize ?: rendition.filesize
                    val container = source.containerFamily ?: rendition.containerFamily
                        ?: return VideoDownloadResolvedDescriptorResult.InvalidResolvedSource(
                            "Resolved Video source has no container identity.",
                        )
                    val mapping = videoContainerMapping(container)
                        ?: return VideoDownloadResolvedDescriptorResult.InvalidResolvedSource(
                            "Unsupported Video container: $container",
                        )
                    val effectiveRendition = rendition.copy(containerFamily = mapping.first)
                    VideoDownloadResolvedDescriptorResult.Success(
                        VideoDownloadSourceDescriptor(
                            identity = VideoDownloadIdentity.from(effectiveRendition, expected),
                            sourceCandidates = (listOf(source.primaryUrl) + source.backupUrls).distinct(),
                            expectedTotalBytes = expected,
                            containerFamily = mapping.first,
                            extension = mapping.second,
                            mimeType = mapping.third,
                            isCurrentAuthority = {
                                source.isCurrentAuthority() && sourceRepository.isCurrentSourceAuthority(rendition)
                            },
                        ),
                    )
                }
            }
        }

    internal fun transferResolved(
        source: VideoDownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: VideoDownloadPartialDescriptor? = null,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (VideoDownloadTransferState) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): VideoDownloadTransferResult = transferEngine.transfer(
        source = source,
        partialFile = partialFile,
        recordedPartial = recordedPartial,
        command = command,
        onProgress = onProgress,
        control = control,
    )

    suspend fun execute(
        rendition: VideoRendition,
        partialFile: File,
        recordedPartial: VideoDownloadPartialDescriptor? = null,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (VideoDownloadTransferState) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): VideoDownloadTransferAttemptResult = when (val resolved = resolveDescriptor(rendition)) {
        is VideoDownloadResolvedDescriptorResult.SourceFailure ->
            VideoDownloadTransferAttemptResult.SourceFailure(resolved.failure)
        is VideoDownloadResolvedDescriptorResult.InvalidResolvedSource ->
            VideoDownloadTransferAttemptResult.InvalidResolvedSource(resolved.detail)
        is VideoDownloadResolvedDescriptorResult.Success -> VideoDownloadTransferAttemptResult.Transfer(
            transferResolved(resolved.source, partialFile, recordedPartial, command, onProgress, control),
        )
    }
}

private fun videoContainerMapping(container: String): Triple<String, String, String>? = when (container.trim().lowercase(Locale.ROOT)) {
    "mp4" -> Triple("mp4", "mp4", "video/mp4")
    "m4v" -> Triple("m4v", "m4v", "video/mp4")
    else -> null
}
