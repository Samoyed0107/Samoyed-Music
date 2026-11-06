package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import java.io.File
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CompletableDeferred

sealed interface DownloadTransferAttemptResult {
    data class SourceFailure(val failure: DownloadSourceFailure) : DownloadTransferAttemptResult
    data class Transfer(
        val result: DownloadTransferResult,
        /** Transient Lite generation fence used again at the publication boundary. */
        val sessionCurrent: (() -> Boolean)? = null,
        val sessionLease: DownloadSessionSideEffectLease? = null,
    ) : DownloadTransferAttemptResult
    data object Superseded : DownloadTransferAttemptResult
    data object ReentrantAttemptRejected : DownloadTransferAttemptResult
}

/**
 * One attempt always re-resolves the ephemeral provider source before touching transfer bytes.
 * Background scheduling, persistence, publication, and product membership remain outside D1-A.
 */
class DownloadTransferRuntime(
    private val sourceRepository: DownloadSourceRepository,
    private val transferEngine: DownloadTransferEngine,
    private val controlExecutor: Executor = DownloadTransferControlExecutor,
) {
    private data class ActiveAttempt(
        val requestIdentity: DownloadRequestIdentity,
        val generation: Long,
        val control: DownloadTransferControl,
        val finished: CompletableDeferred<Unit> = CompletableDeferred(),
        val progressPublications: ProgressPublicationGate = ProgressPublicationGate(),
        val replacementRequested: AtomicBoolean = AtomicBoolean(false),
    )

    private data class ProgressCallbackContext(
        val key: String,
        val generation: Long,
    )

    private data class CallbackActivity(
        val generation: Long,
        var activeCallbacks: Int,
    )

    private val ownershipLock = Any()
    private val nextGeneration = AtomicLong(0L)
    private val activeByPartialPath = mutableMapOf<String, ActiveAttempt>()
    private val callbackActivityByPartialPath = mutableMapOf<String, CallbackActivity>()
    private val progressCallbackContext = ThreadLocal<ProgressCallbackContext?>()

    suspend fun executeAttempt(
        request: DownloadRequestIdentity,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor? = null,
        command: () -> DownloadTransferCommand = { DownloadTransferCommand.Continue },
        onProgress: (DownloadTransferState) -> Unit = {},
    ): DownloadTransferAttemptResult {
        val key = partialKey(partialFile)
        var nextRecordedPartial = recordedPartial
        while (true) {
            when (
                val execution = executeSingleAttempt(
                    key = key,
                    request = request,
                    partialFile = partialFile,
                    recordedPartial = nextRecordedPartial,
                    command = command,
                    onProgress = onProgress,
                )
            ) {
                is SingleAttemptExecution.Completed -> return execution.result
                SingleAttemptExecution.ReplacementRequested -> nextRecordedPartial = null
            }
        }
    }

    private suspend fun executeSingleAttempt(
        key: String,
        request: DownloadRequestIdentity,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor?,
        command: () -> DownloadTransferCommand,
        onProgress: (DownloadTransferState) -> Unit,
    ): SingleAttemptExecution {
        val attempt = ActiveAttempt(
            requestIdentity = request,
            generation = nextGeneration.incrementAndGet(),
            control = DownloadTransferControl(),
        )
        val previous = synchronized(ownershipLock) {
            if (callbackActivityByPartialPath.containsKey(key)) {
                return SingleAttemptExecution.Completed(DownloadTransferAttemptResult.ReentrantAttemptRejected)
            }
            activeByPartialPath.put(key, attempt)
        }
        previous?.progressPublications?.close()
        previous?.control?.request(DownloadTransferCommand.Cancel)
        previous?.finished?.await()

        if (!isCurrent(key, attempt)) {
            finish(key, attempt)
            return SingleAttemptExecution.Completed(DownloadTransferAttemptResult.Superseded)
        }

        try {
            val resolution = sourceRepository.resolve(request)
            if (!isCurrent(key, attempt)) {
                return SingleAttemptExecution.Completed(DownloadTransferAttemptResult.Superseded)
            }

            val result = when (resolution) {
                is DownloadSourceResult.Failure -> publishSourceFailure(key, attempt, resolution.failure)
                is DownloadSourceResult.Success -> {
                    if (resolution.descriptor.requestIdentity != request) {
                        publishSourceFailure(key, attempt,
                            DownloadSourceFailure.InvalidSource("Resolved descriptor identity differs from managed request."))
                    } else if (resolution.descriptor.transferSessionLease?.isCurrent() == false ||
                        resolution.descriptor.transferSessionCurrent?.invoke() == false
                    ) {
                        publishSourceFailure(key, attempt,
                            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
                    } else {
                        if (request.backendProvenance == KugouBackendProvenance.Known(KugouBackend.STANDARD)) {
                            FourIssuePadDiagnostics.standardDownloadStage(
                                FourIssuePadDiagnostics.nextDownloadQueryId(), "D9",
                                quality = request.requestedQuality, result = "START",
                            )
                        }
                        executeResolvedTransfer(
                        key = key,
                        attempt = attempt,
                        source = resolution.descriptor,
                        partialFile = partialFile,
                        recordedPartial = recordedPartial,
                        command = command,
                        onProgress = onProgress,
                    )
                    }
                }
            }
            return if (
                attempt.replacementRequested.get() &&
                result is DownloadTransferAttemptResult.Transfer &&
                result.result.settles(DownloadTransferCommand.Cancel)
            ) {
                SingleAttemptExecution.ReplacementRequested
            } else {
                SingleAttemptExecution.Completed(result)
            }
        } finally {
            finish(key, attempt)
        }
    }

    private sealed interface SingleAttemptExecution {
        data class Completed(val result: DownloadTransferAttemptResult) : SingleAttemptExecution
        data object ReplacementRequested : SingleAttemptExecution
    }

    fun cancel(request: DownloadRequestIdentity, partialFile: File): Boolean =
        requestControl(request, partialFile, DownloadTransferCommand.Cancel)

    fun pause(request: DownloadRequestIdentity, partialFile: File): Boolean =
        requestControl(request, partialFile, DownloadTransferCommand.Pause)

    /**
     * Non-blocking replacement directive for the currently executing progress callback.
     * The callback only requests handoff; the outer executeAttempt starts the replacement
     * after the current transfer has unwound and released physical ownership.
     */
    fun requestReplacement(request: DownloadRequestIdentity, partialFile: File): Boolean {
        val key = partialKey(partialFile)
        val callback = progressCallbackContext.get() ?: return false
        if (callback.key != key) return false

        val replacementRequest = synchronized(ownershipLock) {
            val active = activeByPartialPath[key] ?: return false
            if (active.generation != callback.generation || active.requestIdentity != request) return false
            active.replacementRequested.set(true)
            active to active.control.mark(DownloadTransferCommand.Cancel)
        }
        val (active, cancellation) = replacementRequest
        active.progressPublications.close()
        cancellation?.invoke()
        return true
    }

    private fun requestControl(
        request: DownloadRequestIdentity,
        partialFile: File,
        command: DownloadTransferCommand,
    ): Boolean {
        val controlRequest = synchronized(ownershipLock) {
            val active = activeByPartialPath[partialKey(partialFile)] ?: return false
            if (active.requestIdentity != request) return false
            active to active.control.mark(command)
        }
        val (active, cancellation) = controlRequest
        // Closing the publication gate and marking the command are the synchronous fence. Socket
        // cancellation/close and callback draining may block, so they must never inherit a UI caller.
        active.progressPublications.close()
        controlExecutor.execute {
            cancellation?.invoke()
            active.progressPublications.awaitOtherCallbacks()
        }
        return true
    }

    private fun isCurrent(key: String, attempt: ActiveAttempt): Boolean = synchronized(ownershipLock) {
        activeByPartialPath[key]?.generation == attempt.generation
    }

    private fun publishProgressIfCurrent(
        key: String,
        attempt: ActiveAttempt,
        state: DownloadTransferState,
        onProgress: (DownloadTransferState) -> Unit,
    ) {
        val entered = synchronized(ownershipLock) {
            if (
                activeByPartialPath[key]?.generation != attempt.generation ||
                attempt.control.requestedCommand() != null ||
                !attempt.progressPublications.tryEnter()
            ) {
                false
            } else {
                val activity = callbackActivityByPartialPath[key]
                if (activity == null) {
                    callbackActivityByPartialPath[key] = CallbackActivity(attempt.generation, 1)
                } else {
                    check(activity.generation == attempt.generation) {
                        "Progress callback generation changed while the physical partial remained active."
                    }
                    activity.activeCallbacks += 1
                }
                true
            }
        }
        if (!entered) return

        val previousContext = progressCallbackContext.get()
        progressCallbackContext.set(ProgressCallbackContext(key, attempt.generation))
        try {
            onProgress(state)
        } finally {
            synchronized(ownershipLock) {
                val activity = callbackActivityByPartialPath[key]
                if (activity?.generation == attempt.generation) {
                    activity.activeCallbacks -= 1
                    if (activity.activeCallbacks == 0) {
                        callbackActivityByPartialPath.remove(key)
                    }
                }
            }
            if (previousContext == null) {
                progressCallbackContext.remove()
            } else {
                progressCallbackContext.set(previousContext)
            }
            attempt.progressPublications.exit()
        }
    }

    private fun finish(key: String, attempt: ActiveAttempt) {
        attempt.progressPublications.close()
        synchronized(ownershipLock) {
            if (activeByPartialPath[key]?.generation == attempt.generation) {
                activeByPartialPath.remove(key)
            }
        }
        attempt.finished.complete(Unit)
    }

    private fun partialKey(file: File): String = downloadPartialOwnershipKey(file)

    private fun publishSourceFailure(
        key: String,
        attempt: ActiveAttempt,
        failure: DownloadSourceFailure,
    ): DownloadTransferAttemptResult = synchronized(ownershipLock) {
        if (activeByPartialPath[key]?.generation != attempt.generation) {
            DownloadTransferAttemptResult.Superseded
        } else {
            activeByPartialPath.remove(key)
            DownloadTransferAttemptResult.SourceFailure(failure)
        }
    }

    private fun executeResolvedTransfer(
        key: String,
        attempt: ActiveAttempt,
        source: DownloadSourceDescriptor,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor?,
        command: () -> DownloadTransferCommand,
        onProgress: (DownloadTransferState) -> Unit,
    ): DownloadTransferAttemptResult {
        var result = transferEngine.transfer(
            source = source,
            partialFile = partialFile,
            recordedPartial = recordedPartial,
            command = command,
            onProgress = { state -> publishProgressIfCurrent(key, attempt, state, onProgress) },
            control = attempt.control,
        )

        while (true) {
            if ((source.transferSessionLease?.isCurrent() == false ||
                    source.transferSessionCurrent?.invoke() == false) &&
                result !is DownloadTransferResult.Paused && result !is DownloadTransferResult.Cancelled
            ) {
                result = transferEngine.settleExternalCommand(
                    source = source, partialFile = partialFile,
                    command = DownloadTransferCommand.Pause,
                    bytesHint = result.state.bytesTransferred,
                )
            }
            when (val publication = terminalPublication(key, attempt, result)) {
                TerminalPublication.Accepted -> return DownloadTransferAttemptResult.Transfer(
                    result = result,
                    sessionCurrent = source.transferSessionCurrent,
                    sessionLease = source.transferSessionLease,
                )
                TerminalPublication.Superseded -> return DownloadTransferAttemptResult.Superseded
                is TerminalPublication.Settle -> {
                    result = transferEngine.settleExternalCommand(
                        source = source,
                        partialFile = partialFile,
                        command = publication.command,
                        bytesHint = result.state.bytesTransferred,
                    )
                }
            }
        }
    }

    private fun terminalPublication(
        key: String,
        attempt: ActiveAttempt,
        result: DownloadTransferResult,
    ): TerminalPublication = synchronized(ownershipLock) {
        if (activeByPartialPath[key]?.generation != attempt.generation) {
            TerminalPublication.Superseded
        } else {
            val requested = attempt.control.requestedCommand()
            if (requested == null || result.settles(requested)) {
                activeByPartialPath.remove(key)
                TerminalPublication.Accepted
            } else {
                TerminalPublication.Settle(requested)
            }
        }
    }

    private sealed interface TerminalPublication {
        data object Accepted : TerminalPublication
        data object Superseded : TerminalPublication
        data class Settle(val command: DownloadTransferCommand) : TerminalPublication
    }

    private fun DownloadTransferResult.settles(command: DownloadTransferCommand): Boolean = when (command) {
        DownloadTransferCommand.Cancel -> this is DownloadTransferResult.Cancelled ||
            (this is DownloadTransferResult.Failed && failure is DownloadTransferFailure.Io)
        DownloadTransferCommand.Pause -> this is DownloadTransferResult.Paused ||
            this is DownloadTransferResult.Cancelled ||
            (this is DownloadTransferResult.Failed && failure is DownloadTransferFailure.Io)
        DownloadTransferCommand.Continue -> true
    }

    private class ProgressPublicationGate {
        private val lock = ReentrantLock()
        private val drained = lock.newCondition()
        private var closed = false
        private var inFlightCallbacks = 0
        private val callbacksByThread = IdentityHashMap<Thread, Int>()

        fun tryEnter(): Boolean = lock.withLock {
            if (closed) return false
            inFlightCallbacks += 1
            val thread = Thread.currentThread()
            callbacksByThread[thread] = (callbacksByThread[thread] ?: 0) + 1
            true
        }

        fun exit() = lock.withLock {
            val thread = Thread.currentThread()
            val count = callbacksByThread[thread] ?: error("Progress callback exit without matching entry.")
            if (count == 1) callbacksByThread.remove(thread) else callbacksByThread[thread] = count - 1
            inFlightCallbacks -= 1
            drained.signalAll()
        }

        fun close() = lock.withLock {
            closed = true
        }

        fun awaitOtherCallbacks() = lock.withLock {
            val ownCallbacks = callbacksByThread[Thread.currentThread()] ?: 0
            while (inFlightCallbacks > ownCallbacks) {
                drained.awaitUninterruptibly()
            }
        }
    }
}

private object DownloadTransferControlExecutor : Executor {
    private val delegate = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "download-transfer-control").apply { isDaemon = true }
    }

    override fun execute(command: Runnable) = delegate.execute(command)
}

internal fun downloadPartialOwnershipKey(
    file: File,
    windowsCaseInsensitive: Boolean = File.separatorChar == '\\',
): String {
    val normalized = file.toPath().toAbsolutePath().normalize().toString()
    return if (windowsCaseInsensitive) normalized.lowercase(Locale.ROOT) else normalized
}
