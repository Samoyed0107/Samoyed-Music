package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTransferConcurrencyTest {
    @Test
    fun secondAttemptSupersedesBlockedFirst_andOnlySecondCanComplete() {
        val request = request()
        val partial = tempFile()
        val firstRead = BlockingInputStream()
        val opens = AtomicInteger(0)
        val transport = DownloadTransferTransport { _, _ ->
            if (opens.incrementAndGet() == 1) {
                response(firstRead, 8)
            } else {
                response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
            }
        }
        val runtime = runtime(request, transport)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit<DownloadTransferAttemptResult> {
                runBlocking { runtime.executeAttempt(request, partial) }
            }
            assertTrue(firstRead.entered.await(2, TimeUnit.SECONDS))

            val second = executor.submit<DownloadTransferAttemptResult> {
                runBlocking { runtime.executeAttempt(request, partial) }
            }

            assertTrue(first.get(2, TimeUnit.SECONDS) is DownloadTransferAttemptResult.Superseded)
            val secondResult = second.get(2, TimeUnit.SECONDS)
            assertTrue(secondResult is DownloadTransferAttemptResult.Transfer)
            assertTrue((secondResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
            assertEquals("abcdefgh", partial.readText())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun cancelWhileBlockedInterruptsRead_andNeverPublishesLaterProgressOrCompletion() {
        val request = request()
        val partial = tempFile()
        val blocking = BlockingInputStream()
        val progress = mutableListOf<DownloadTransferState>()
        val runtime = runtime(request, DownloadTransferTransport { _, _ -> response(blocking, 8) })
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit<DownloadTransferAttemptResult> {
                runBlocking { runtime.executeAttempt(request, partial, onProgress = progress::add) }
            }
            assertTrue(blocking.entered.await(2, TimeUnit.SECONDS))

            assertTrue(runtime.cancel(request, partial))
            val result = future.get(2, TimeUnit.SECONDS)

            assertTrue(result is DownloadTransferAttemptResult.Transfer)
            assertTrue((result as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.Cancelled)
            assertTrue(blocking.closed)
            assertTrue(progress.isEmpty())
            assertFalse(partial.exists())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun pauseWhileBlockedInterruptsRead_andNoLaterAcceptedProgress() {
        val request = request()
        val partial = tempFile()
        val blocking = BlockingInputStream()
        val progress = mutableListOf<DownloadTransferState>()
        val runtime = runtime(request, DownloadTransferTransport { _, _ -> response(blocking, 8) })
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit<DownloadTransferAttemptResult> {
                runBlocking { runtime.executeAttempt(request, partial, onProgress = progress::add) }
            }
            assertTrue(blocking.entered.await(2, TimeUnit.SECONDS))

            assertTrue(runtime.pause(request, partial))
            val result = future.get(2, TimeUnit.SECONDS)

            assertTrue(result is DownloadTransferAttemptResult.Transfer)
            assertTrue((result as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.Paused)
            assertTrue(blocking.closed)
            assertTrue(progress.isEmpty())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun lateOldResolutionAfterReplacement_isSupersededAndCannotOpenTransport() = runBlocking {
        val request = request()
        val partial = tempFile()
        val firstResolveEntered = CompletableDeferred<Unit>()
        val releaseFirstResolve = CompletableDeferred<Unit>()
        val resolves = AtomicInteger(0)
        val opens = AtomicInteger(0)
        val runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository {
                if (resolves.incrementAndGet() == 1) {
                    firstResolveEntered.complete(Unit)
                    releaseFirstResolve.await()
                }
                DownloadSourceResult.Success(descriptor(request))
            },
            transferEngine = DownloadTransferEngine(
                DownloadTransferTransport { _, _ ->
                    opens.incrementAndGet()
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
            ),
        )
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val oldAttempt = async(dispatcher) { runtime.executeAttempt(request, partial) }
            firstResolveEntered.await()

            val replacement = async(dispatcher) { runtime.executeAttempt(request, partial) }
            withContext(dispatcher) { Unit }
            releaseFirstResolve.complete(Unit)

            assertTrue(oldAttempt.await() is DownloadTransferAttemptResult.Superseded)
            val replacementResult = replacement.await()
            assertTrue(replacementResult is DownloadTransferAttemptResult.Transfer)
            assertTrue((replacementResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
            assertEquals(1, opens.get())
        } finally {
            releaseFirstResolve.complete(Unit)
            dispatcher.close()
        }
    }

    @Test
    fun cancelFencesProgressImmediately_withoutBlockingCallerOnCallbackDrain() {
        val request = request()
        val partial = tempFile()
        val progressEntered = CountDownLatch(1)
        val releaseProgress = CountDownLatch(1)
        val progressCount = AtomicInteger(0)
        val cancelResult = AtomicReference<Boolean>()
        val input = FirstChunkThenBlockInputStream()
        val runtime = runtime(
            request,
            DownloadTransferTransport { _, _ -> response(input, 8) },
        )
        val executor = Executors.newFixedThreadPool(2)
        try {
            val transfer = executor.submit<DownloadTransferAttemptResult> {
                runBlocking {
                    runtime.executeAttempt(
                        request = request,
                        partialFile = partial,
                        onProgress = {
                            progressCount.incrementAndGet()
                            progressEntered.countDown()
                            assertTrue(releaseProgress.await(2, TimeUnit.SECONDS))
                        },
                    )
                }
            }
            assertTrue(progressEntered.await(2, TimeUnit.SECONDS))

            val cancel = executor.submit<Boolean> {
                runtime.cancel(request, partial).also(cancelResult::set)
            }
            assertTrue(cancel.get(2, TimeUnit.SECONDS))
            releaseProgress.countDown()

            val result = transfer.get(2, TimeUnit.SECONDS)
            assertTrue(result is DownloadTransferAttemptResult.Transfer)
            assertTrue((result as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.Cancelled)
            assertEquals(1, progressCount.get())
            assertEquals(true, cancelResult.get())
        } finally {
            releaseProgress.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun pauseDispatchesTransportCancelOffCallerThread_andOwnerClosesResponse() {
        val request = request()
        val partial = tempFile()
        val blocking = BlockingInputStream()
        val queued = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        val runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository { DownloadSourceResult.Success(descriptor(request)) },
            transferEngine = DownloadTransferEngine(
                DownloadTransferTransport { _, _ -> response(blocking, 8) },
            ),
            controlExecutor = java.util.concurrent.Executor(queued::add),
        )
        val transferExecutor = Executors.newSingleThreadExecutor()
        try {
            val transfer = transferExecutor.submit<DownloadTransferAttemptResult> {
                runBlocking { runtime.executeAttempt(request, partial) }
            }
            assertTrue(blocking.entered.await(2, TimeUnit.SECONDS))

            val caller = Thread.currentThread()
            assertTrue(runtime.pause(request, partial))
            assertFalse(blocking.closed)
            val controlThread = AtomicReference<Thread>()
            Thread({
                controlThread.set(Thread.currentThread())
                queued.poll(2, TimeUnit.SECONDS)?.run()
            }, "test-control-worker").apply { start(); join(2_000) }

            val result = transfer.get(2, TimeUnit.SECONDS) as DownloadTransferAttemptResult.Transfer
            assertTrue(result.result is DownloadTransferResult.Paused)
            assertTrue(blocking.closed)
            assertNotEquals(caller, controlThread.get())
            assertNotEquals(controlThread.get(), blocking.closeThread)
        } finally {
            transferExecutor.shutdownNow()
        }
    }

    @Test
    fun replacementWait_suspendsInsteadOfBlockingSingleThreadDispatcher() = runBlocking {
        val request = request()
        val partial = tempFile()
        val firstResolveEntered = CompletableDeferred<Unit>()
        val releaseFirstResolve = CompletableDeferred<Unit>()
        val resolves = AtomicInteger(0)
        val opens = AtomicInteger(0)
        val runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository {
                if (resolves.incrementAndGet() == 1) {
                    firstResolveEntered.complete(Unit)
                    releaseFirstResolve.await()
                }
                DownloadSourceResult.Success(descriptor(request))
            },
            transferEngine = DownloadTransferEngine(
                DownloadTransferTransport { _, _ ->
                    opens.incrementAndGet()
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
            ),
        )
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val first = async(dispatcher) { runtime.executeAttempt(request, partial) }
            firstResolveEntered.await()

            val replacement = async(dispatcher) { runtime.executeAttempt(request, partial) }
            withContext(dispatcher) { Unit }
            releaseFirstResolve.complete(Unit)

            assertTrue(first.await() is DownloadTransferAttemptResult.Superseded)
            val replacementResult = replacement.await()
            assertTrue(replacementResult is DownloadTransferAttemptResult.Transfer)
            assertTrue((replacementResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
            assertEquals(1, opens.get())
        } finally {
            releaseFirstResolve.complete(Unit)
            dispatcher.close()
        }
    }

    @Test
    fun progressCallback_canRequestCancelReentrantly_withoutDeadlockOrLaterProgress() = runBlocking {
        val request = request()
        val partial = tempFile()
        lateinit var runtime: DownloadTransferRuntime
        var progressCount = 0
        runtime = runtime(
            request,
            DownloadTransferTransport { _, _ -> response(ByteArrayInputStream("abcdefgh".toByteArray()), 8) },
        )

        val result = runtime.executeAttempt(
            request = request,
            partialFile = partial,
            onProgress = {
                progressCount += 1
                assertTrue(runtime.cancel(request, partial))
            },
        )

        assertTrue(result is DownloadTransferAttemptResult.Transfer)
        assertTrue((result as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.Cancelled)
        assertEquals(1, progressCount)
        assertFalse(partial.exists())
    }

    @Test
    fun progressCallback_canRequestPauseReentrantly_withoutDeadlockOrLaterProgress() = runBlocking {
        val request = request()
        val partial = tempFile()
        lateinit var runtime: DownloadTransferRuntime
        var progressCount = 0
        runtime = runtime(
            request,
            DownloadTransferTransport { _, _ -> response(ByteArrayInputStream("abcdefgh".toByteArray()), 8) },
        )

        val result = runtime.executeAttempt(
            request = request,
            partialFile = partial,
            onProgress = {
                progressCount += 1
                assertTrue(runtime.pause(request, partial))
            },
        )

        assertTrue(result is DownloadTransferAttemptResult.Transfer)
        assertTrue((result as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.Paused)
        assertEquals(1, progressCount)
        assertTrue(partial.exists())
        assertEquals(4L, partial.length())
    }

    @Test(timeout = 3_000L)
    fun directSameStackExecuteAttemptFromProgress_isRejectedWithoutAuthorityCorruptionOrWriterOverlap() {
        val request = request()
        val partial = tempFile()
        val fileAccess = TrackingFileAccess()
        lateinit var runtime: DownloadTransferRuntime
        var nestedResult: DownloadTransferAttemptResult? = null
        runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository { DownloadSourceResult.Success(descriptor(request)) },
            transferEngine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ ->
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
                fileAccess = fileAccess,
            ),
        )

        val outerResult = runBlocking {
            runtime.executeAttempt(
                request = request,
                partialFile = partial,
                onProgress = {
                    if (nestedResult == null) {
                        nestedResult = runBlocking { runtime.executeAttempt(request, partial) }
                    }
                },
            )
        }

        assertTrue(nestedResult is DownloadTransferAttemptResult.ReentrantAttemptRejected)
        assertTrue(outerResult is DownloadTransferAttemptResult.Transfer)
        assertTrue((outerResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
        assertEquals(1, fileAccess.maxConcurrentWriters.get())
        assertEquals(listOf("open", "close"), fileAccess.writerEvents)
    }

    @Test(timeout = 3_000L)
    fun crossThreadExecuteAttemptFromProgress_dispatchersDefault_isRejectedBeforeReplacementSideEffects() {
        val request = request()
        val partial = tempFile()
        val fileAccess = TrackingFileAccess()
        val resolves = AtomicInteger(0)
        val opens = AtomicInteger(0)
        lateinit var runtime: DownloadTransferRuntime
        var nestedResult: DownloadTransferAttemptResult? = null
        runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository {
                resolves.incrementAndGet()
                DownloadSourceResult.Success(descriptor(request))
            },
            transferEngine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ ->
                    opens.incrementAndGet()
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
                fileAccess = fileAccess,
            ),
        )

        val outerResult = runBlocking {
            runtime.executeAttempt(
                request = request,
                partialFile = partial,
                onProgress = {
                    if (nestedResult == null) {
                        nestedResult = runBlocking(Dispatchers.Default) {
                            runtime.executeAttempt(request, partial)
                        }
                    }
                },
            )
        }

        assertTrue(nestedResult is DownloadTransferAttemptResult.ReentrantAttemptRejected)
        assertTrue(outerResult is DownloadTransferAttemptResult.Transfer)
        assertTrue((outerResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
        assertEquals(1, resolves.get())
        assertEquals(1, opens.get())
        assertEquals(1, fileAccess.maxConcurrentWriters.get())
        assertEquals(listOf("open", "close"), fileAccess.writerEvents)
    }

    @Test(timeout = 3_000L)
    fun progressCallback_canRequestReplacementNonBlocking_thenRuntimeHandsOffAfterWriterClose() = runBlocking {
        val request = request()
        val partial = tempFile()
        val fileAccess = TrackingFileAccess()
        val resolves = AtomicInteger(0)
        val transportOpens = AtomicInteger(0)
        val replacementRequestReturned = AtomicBoolean(false)
        val progressHashes = mutableListOf<String>()
        lateinit var runtime: DownloadTransferRuntime
        runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository {
                val resolve = resolves.incrementAndGet()
                DownloadSourceResult.Success(
                    descriptor(request).copy(
                        providerRenditionHash = if (resolve == 1) HASH else REPLACEMENT_HASH,
                        sourceCandidates = listOf("https://cdn.example/file-$resolve.mp3"),
                    ),
                )
            },
            transferEngine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ ->
                    if (transportOpens.incrementAndGet() > 1) {
                        assertTrue(replacementRequestReturned.get())
                    }
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
                fileAccess = fileAccess,
            ),
        )

        val result = runtime.executeAttempt(
            request = request,
            partialFile = partial,
            onProgress = { state ->
                val renditionHash = requireNotNull(state.partial).providerRenditionHash
                progressHashes += renditionHash
                if (renditionHash == HASH) {
                    assertTrue(runtime.requestReplacement(request, partial))
                    replacementRequestReturned.set(true)
                }
            },
        )

        assertTrue(result is DownloadTransferAttemptResult.Transfer)
        val transfer = (result as DownloadTransferAttemptResult.Transfer).result
        assertTrue(transfer is DownloadTransferResult.BytesComplete)
        assertEquals(REPLACEMENT_HASH, requireNotNull(transfer.state.partial).providerRenditionHash)
        assertEquals(2, resolves.get())
        assertEquals(2, transportOpens.get())
        assertTrue(replacementRequestReturned.get())
        assertEquals(1, progressHashes.count { it == HASH })
        assertTrue(progressHashes.drop(1).all { it == REPLACEMENT_HASH })
        assertEquals(1, fileAccess.maxConcurrentWriters.get())
        assertEquals(listOf("open", "close", "open", "close"), fileAccess.writerEvents)
        assertEquals("abcdefgh", partial.readText())
    }

    @Test(timeout = 3_000L)
    fun crossThreadExecuteAttemptFromProgress_executorFuture_isRejectedWithoutCancellingOuterAttempt() = runBlocking {
        val request = request()
        val partial = tempFile()
        val opens = AtomicInteger(0)
        val resolves = AtomicInteger(0)
        val fileAccess = TrackingFileAccess()
        lateinit var runtime: DownloadTransferRuntime
        val replacementExecutor = Executors.newSingleThreadExecutor()
        var nestedResult: DownloadTransferAttemptResult? = null
        runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository {
                resolves.incrementAndGet()
                DownloadSourceResult.Success(descriptor(request))
            },
            transferEngine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ ->
                    opens.incrementAndGet()
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
                fileAccess = fileAccess,
            ),
        )
        try {
            val outerResult = runtime.executeAttempt(
                request = request,
                partialFile = partial,
                onProgress = {
                    if (nestedResult == null) {
                        val future = replacementExecutor.submit<DownloadTransferAttemptResult> {
                            runBlocking { runtime.executeAttempt(request, partial) }
                        }
                        nestedResult = future.get(1, TimeUnit.SECONDS)
                    }
                },
            )

            assertTrue(nestedResult is DownloadTransferAttemptResult.ReentrantAttemptRejected)
            assertTrue(outerResult is DownloadTransferAttemptResult.Transfer)
            assertTrue((outerResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
            assertEquals(1, resolves.get())
            assertEquals(1, opens.get())
            assertEquals(1, fileAccess.maxConcurrentWriters.get())
            assertEquals(listOf("open", "close"), fileAccess.writerEvents)
            assertEquals("abcdefgh", partial.readText())
        } finally {
            replacementExecutor.shutdownNow()
        }
    }

    @Test(timeout = 3_000L)
    fun callbackActiveForOnePartial_doesNotRejectDifferentPartial() = runBlocking {
        val request = request()
        val firstPartial = tempFile()
        val secondPartial = tempFile()
        val opens = AtomicInteger(0)
        lateinit var runtime: DownloadTransferRuntime
        val executor = Executors.newSingleThreadExecutor()
        var nestedResult: DownloadTransferAttemptResult? = null
        runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository { DownloadSourceResult.Success(descriptor(request)) },
            transferEngine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ ->
                    opens.incrementAndGet()
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
            ),
        )
        try {
            val firstResult = runtime.executeAttempt(
                request = request,
                partialFile = firstPartial,
                onProgress = {
                    if (nestedResult == null) {
                        nestedResult = executor.submit<DownloadTransferAttemptResult> {
                            runBlocking { runtime.executeAttempt(request, secondPartial) }
                        }.get(1, TimeUnit.SECONDS)
                    }
                },
            )

            assertTrue(firstResult is DownloadTransferAttemptResult.Transfer)
            assertTrue((firstResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
            assertTrue(nestedResult is DownloadTransferAttemptResult.Transfer)
            assertTrue((nestedResult as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
            assertEquals(2, opens.get())
            assertEquals("abcdefgh", firstPartial.readText())
            assertEquals("abcdefgh", secondPartial.readText())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test(timeout = 3_000L)
    fun callbackException_clearsSharedCallbackActivityForLaterSamePartialAttempt() = runBlocking {
        val request = request()
        val partial = tempFile()
        lateinit var runtime: DownloadTransferRuntime
        var threw = false
        runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository { DownloadSourceResult.Success(descriptor(request)) },
            transferEngine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ ->
                    response(ByteArrayInputStream("abcdefgh".toByteArray()), 8)
                },
                bufferSize = 4,
            ),
        )

        try {
            runtime.executeAttempt(
                request = request,
                partialFile = partial,
                onProgress = { throw IllegalStateException("callback failure") },
            )
        } catch (_: IllegalStateException) {
            threw = true
        }

        assertTrue(threw)
        val retry = runtime.executeAttempt(request, partial)
        assertTrue(retry is DownloadTransferAttemptResult.Transfer)
        assertTrue((retry as DownloadTransferAttemptResult.Transfer).result is DownloadTransferResult.BytesComplete)
    }

    @Test
    fun windowsCaseAliases_shareOneOwnershipKey_withoutLowercasingCaseSensitivePlatforms() {
        val upper = File("build/D1-Key-Test/Partial.BIN")
        val lower = File("build/d1-key-test/partial.bin")

        assertEquals(downloadPartialOwnershipKey(upper, true), downloadPartialOwnershipKey(lower, true))
        assertNotEquals(downloadPartialOwnershipKey(upper, false), downloadPartialOwnershipKey(lower, false))
    }

    @Test
    fun relativeAndAbsoluteAliases_shareOneOwnershipKey_butDifferentFilesDoNot() {
        val relative = File("build/d1-key-test/../d1-key-test/partial.bin")
        val absolute = relative.absoluteFile
        val different = File("build/d1-key-test/other.bin")

        assertEquals(downloadPartialOwnershipKey(relative, false), downloadPartialOwnershipKey(absolute, false))
        assertNotEquals(downloadPartialOwnershipKey(relative, false), downloadPartialOwnershipKey(different, false))
    }

    private fun runtime(request: DownloadRequestIdentity, transport: DownloadTransferTransport): DownloadTransferRuntime =
        DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository { DownloadSourceResult.Success(descriptor(request)) },
            transferEngine = DownloadTransferEngine(transport, bufferSize = 4),
        )

    private class BlockingInputStream : InputStream() {
        val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)
        @Volatile private var transportCancelled: Boolean = false
        @Volatile var closed: Boolean = false
            private set
        @Volatile var closeThread: Thread? = null
            private set

        override fun read(): Int {
            val one = ByteArray(1)
            val count = read(one, 0, 1)
            return if (count < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            entered.countDown()
            release.await(2, TimeUnit.SECONDS)
            if (transportCancelled || closed) throw IOException("cancelled")
            return -1
        }

        fun cancelTransport() {
            transportCancelled = true
            release.countDown()
        }

        override fun close() {
            closeThread = Thread.currentThread()
            closed = true
            release.countDown()
        }
    }

    private class FirstChunkThenBlockInputStream : InputStream() {
        private val firstChunk = "abcd".toByteArray()
        private var firstDelivered = false
        private val release = CountDownLatch(1)
        @Volatile private var transportCancelled = false
        @Volatile private var closed = false

        override fun read(): Int {
            val one = ByteArray(1)
            val count = read(one, 0, 1)
            return if (count < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!firstDelivered) {
                firstDelivered = true
                val count = minOf(len, firstChunk.size)
                firstChunk.copyInto(b, destinationOffset = off, endIndex = count)
                return count
            }
            release.await(2, TimeUnit.SECONDS)
            if (transportCancelled || closed) throw IOException("cancelled")
            return -1
        }

        fun cancelTransport() {
            transportCancelled = true
            release.countDown()
        }

        override fun close() {
            closed = true
            release.countDown()
        }
    }

    private class TrackingFileAccess : DownloadPartialFileAccess {
        val maxConcurrentWriters = AtomicInteger(0)
        val writerEvents: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val activeWriters = AtomicInteger(0)

        override fun ensureParent(file: File) = SystemDownloadPartialFileAccess.ensureParent(file)

        override fun exists(file: File): Boolean = SystemDownloadPartialFileAccess.exists(file)

        override fun length(file: File): Long = SystemDownloadPartialFileAccess.length(file)

        override fun truncate(file: File) = SystemDownloadPartialFileAccess.truncate(file)

        override fun delete(file: File) = SystemDownloadPartialFileAccess.delete(file)

        override fun openOutput(file: File, append: Boolean): OutputStream {
            val delegate = SystemDownloadPartialFileAccess.openOutput(file, append)
            val active = activeWriters.incrementAndGet()
            maxConcurrentWriters.updateAndGet { current -> maxOf(current, active) }
            writerEvents += "open"
            return object : FilterOutputStream(delegate) {
                private val closed = AtomicBoolean(false)

                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    try {
                        super.close()
                    } finally {
                        writerEvents += "close"
                        activeWriters.decrementAndGet()
                    }
                }
            }
        }
    }

    private fun response(
        input: InputStream,
        length: Long,
        cancelAction: () -> Unit = {
            when (input) {
                is BlockingInputStream -> input.cancelTransport()
                is FirstChunkThenBlockInputStream -> input.cancelTransport()
            }
        },
    ) = DownloadTransferResponse(
        statusCode = 200,
        input = input,
        contentLength = length,
        contentRangeStart = null,
        contentRangeEnd = null,
        contentRangeTotal = null,
        cancelAction = cancelAction,
    )

    private fun request() = DownloadRequestIdentity(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
        AudioQuality.Standard,
        HASH,
    )

    private fun descriptor(request: DownloadRequestIdentity) = DownloadSourceDescriptor(
        requestIdentity = request,
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = 8,
        durationMs = 1_000,
        sourceCandidates = listOf("https://cdn.example/file.mp3"),
        providerFallback = false,
    )

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("d1-concurrency-test").toFile().apply { deleteOnExit() }
        return File(dir, "partial.bin").apply { deleteOnExit() }
    }

    private companion object {
        const val HASH = "e255c7511aed08294d531664b0be6805"
        const val REPLACEMENT_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
}
