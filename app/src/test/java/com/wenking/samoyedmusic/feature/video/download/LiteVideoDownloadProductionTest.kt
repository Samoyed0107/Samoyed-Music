package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.video.*
import com.wenking.samoyedmusic.feature.video.download.library.*
import com.wenking.samoyedmusic.feature.video.download.platform.*
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.nio.file.Files
import kotlinx.coroutines.*
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

/** All Provider exchanges are in-memory; media HTTP is restricted to the loopback fixture. */
class LiteVideoDownloadProductionTest {
    @Test
    fun liteActionUsesSharedOwnerCoordinatorAndRejectsDisabledAndForgedChoices() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val runtime = Runtime(repository, adapter)
        val owner = owner(runtime, adapter, this)
        owner.open(VIDEO, null).join()
        owner.download().join()
        assertEquals(VideoDownloadProductPhase.ChoosingRendition, owner.state.phase)
        assertEquals(listOf("标清", "高清", "超清", "蓝光"), owner.state.options.map { it.label })
        owner.state.options.filterNot { it.enabled }.forEach { owner.selectRendition(it).join() }
        val hd = owner.state.options.single { it.enabled }
        owner.selectRendition(hd.copy(rendition = hd.rendition.copy(providerHash = "e".repeat(32)))).join()
        assertTrue(repository.loadState().activeAttemptsById.isEmpty())
        owner.selectRendition(hd).join()
        val attempt = repository.loadState().activeAttemptsById.values.single()
        assertEquals(KugouBackend.LITE, attempt.identity.rendition.backend)
        assertEquals(HASH, attempt.identity.rendition.providerHash)
        assertEquals(SEARCH_HASH, attempt.identity.toVideoRendition().liteSearchMvHash)
        assertEquals(listOf(attempt.operationId), runtime.scheduled)
        assertTrue(wire.behaviors.all { it == "download" })
    }

    @Test
    fun denialAtDisplayAndRevocationBeforeSubmitCreateNoJob() = runBlocking {
        for (revokeAfterDisplay in listOf(false, true)) {
            val wire = Wire().apply { denied = !revokeAfterDisplay }
            val adapter = wire.adapter()
            val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
            val runtime = Runtime(repository, adapter)
            val owner = owner(runtime, adapter, this)
            owner.open(VIDEO, null).join()
            owner.download().join()
            val hd = owner.state.options.single { it.rendition.providerHash == HASH }
            wire.denied = true
            owner.selectRendition(hd).join()
            assertTrue(repository.loadState().activeAttemptsById.isEmpty())
            assertTrue(runtime.scheduled.isEmpty())
            assertEquals(0, wire.sourceCalls)
        }
    }

    @Test
    fun cmd123BindsDetailHdHashAndKeepsPrimaryAndBackupWithFreshDownloadRights() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        val resolved = adapter.resolve(hd) as VideoSourceResolutionResult.Success
        assertEquals(hd, resolved.source.rendition)
        assertEquals(listOf(wire.primary, wire.backup), listOf(resolved.source.primaryUrl) + resolved.source.backupUrls)
        assertEquals(32L, resolved.source.expectedFileSize)
        assertEquals(listOf("123"), wire.commands)
        assertEquals(listOf(HASH), wire.sourceHashes)
        assertEquals(listOf("download", "download"), wire.behaviors)
        wire.now += 3_601L
        adapter.resolve(hd)
        assertEquals(2, wire.sourceCalls)
        assertEquals(3, wire.behaviors.size)
    }

    @Test
    fun sourceAndDetailMismatchesAndRestrictedQualitiesFailClosed() = runBlocking {
        val mutations: List<(Wire) -> Unit> = listOf(
            { it.detailId = "998877" }, { it.detailHash = "d".repeat(32) },
            { it.sourceHash = "e".repeat(32) }, { it.sourceSize = 33L },
            { it.primary = ""; it.backup = "" }, { it.sourceStatus = 0 },
            { it.privilegeId = "998877" }, { it.privilegeHash = "f".repeat(32) },
            { it.denied = true }, { it.privilegeStatus = 8 },
        )
        for (mutate in mutations) {
            val wire = Wire()
            val adapter = wire.adapter()
            val hd = wire.hd(adapter)
            mutate(wire)
            assertTrue(adapter.resolve(hd) is VideoSourceResolutionResult.Failure)
        }
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        for (tier in listOf("sd", "sq", "rq", "fhd")) {
            assertTrue(adapter.resolve(hd.copy(providerTier = tier)) is VideoSourceResolutionResult.Failure)
        }
    }


    @Test
    fun signedExtensionlessSourceAndMalformedSiblingRemainUsable() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        wire.primary = "https://fsmvpc.kugou.com/media%2Fstream?signature=a%2Bb&expires=123"
        wire.backup = "file:///invalid-backup"
        val result = adapter.resolve(hd) as VideoSourceResolutionResult.Success
        assertEquals(wire.primary, result.source.primaryUrl)
        assertTrue(result.source.backupUrls.isEmpty())
        wire.primary = "file:///invalid-primary"
        wire.backup = "https://fsmvpc.kugou.com/backup?signature=123"
        assertEquals(wire.backup, (adapter.resolve(hd) as VideoSourceResolutionResult.Success).source.primaryUrl)
    }


    @Test
    fun downloadFiltersUnsafeCandidatesAndRejectsOnlyWhenNoTrustedProviderSourceRemains() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        for (unsafe in listOf("https://foreign.invalid/media", "https://127.0.0.1/private", "http://192.168.0.1/private", "file:///tmp/media", "https://user@fsmvpc.kugou.com/media", "https://fsmvpc.kugou.com:444/media")) {
            wire.primary = unsafe
            wire.backup = "https://fsmvpc.kugou.com/valid?signature=123"
            assertEquals(wire.backup, (adapter.resolve(hd) as VideoSourceResolutionResult.Success).source.primaryUrl)
            wire.backup = ""
            assertTrue(unsafe, adapter.resolve(hd) is VideoSourceResolutionResult.Failure)
        }
    }

    @Test
    fun backendDispatchNeverUsesStandardForLiteAndOldStandardCompletionDoesNotSatisfyLite() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val lite = wire.hd(adapter)
        val standard = lite.copy(backend = KugouBackend.STANDARD, liteSearchMvHash = null)
        var standardCalls = 0
        val sources = backendVideoDownloadSourceRepository(
            VideoSourceRepository { standardCalls++; VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse) },
            adapter,
        )
        sources.resolve(lite)
        assertEquals(0, standardCalls)
        sources.resolve(standard)
        assertEquals(1, standardCalls)
        val disk = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(disk)
        val runtime = Runtime(repository, sources)
        val old = runtime.admit(standard, VideoDownloadPresentation("Standard", 1), 1)
        repository.commitCompleted(old.managedVideoDownloadId, CompletedVideoDownload(
            old.operationId, old.managedVideoDownloadId, old.identity, old.presentation,
            VideoPublishedAsset("external_primary", 9, "content://media/external_primary/video/media/9", 32), 2,
        ))
        // An actual pre-backend record has no backend field at all, and must stay Standard.
        val legacy = com.google.gson.JsonParser.parseString(disk.read()!!).asJsonObject
        legacy["completed"].asJsonArray[0].asJsonObject["identity"].asJsonObject.remove("backend")
        disk.write(legacy.toString())
        assertEquals(KugouBackend.STANDARD, AtomicFileVideoDownloadRepository(disk)
            .getCompletedByOperationId(old.operationId)!!.identity.rendition.backend)
        val owner = owner(runtime, adapter, this)
        owner.open(VIDEO, null).join()
        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        owner.download().join()
        owner.selectRendition(owner.state.options.single { it.enabled }).join()
        val current = repository.loadState().activeAttemptsById.values.single()
        assertNotEquals(old.managedVideoDownloadId, current.managedVideoDownloadId)
        val restored = AtomicFileVideoDownloadRepository(disk).getAttemptByOperationId(current.operationId)!!
        assertEquals(lite, restored.identity.toVideoRendition())
        assertFalse(disk.read()!!.contains("https://"))
    }

    @Test
    fun currentAuthorityIsRequiredAndAuthorityChangeDuringExchangeCannotAdmitSource() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        wire.authority = null
        assertTrue(adapter.resolve(hd) is VideoSourceResolutionResult.Failure)
        wire.authority = AUTHORITY
        wire.afterSource = { wire.authority = AUTHORITY.copy(credentialEpoch = 2) }
        assertTrue(adapter.resolve(hd) is VideoSourceResolutionResult.Failure)
    }

    @Test
    fun anonymousContextStillUsesDownloadBehaviorAndCmd123WithoutPlaybackCmd104() = runBlocking {
        val wire = Wire().apply { authority = AUTHORITY.copy(deviceContext = AUTHORITY.deviceContext.copy(
            kind = LiteVideoContextKind.ANONYMOUS_LITE_529, dfid = "-",
        )) }
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        assertTrue(adapter.resolve(hd) is VideoSourceResolutionResult.Success)
        assertEquals(listOf("123"), wire.commands)
        assertTrue(wire.behaviors.all { it == "download" })
    }

    @Test
    fun cdnConnectionResetGetsFreshSourceAndManualRetryAfterBoundRechecksRights() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        var reset = true
        val opened = mutableListOf<String>()
        val engine = VideoDownloadTransferEngine(object : com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long): com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse {
                opened += url
                if (reset) throw java.net.SocketException("ECONNRESET fixture on $url")
                return com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse(200, java.io.ByteArrayInputStream(ByteArray(32)), 32, null, null, null)
            }
        })
        val disk = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(disk)
        val root = Files.createTempDirectory("lite-cdn-renewal").toFile()
        try {
            val lifecycle = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(root), adapter, engine)
            val controller = VideoDownloadExecutionController(repository, lifecycle, VideoDownloadCoordinator(repository, Publisher()))
            val attempt = lifecycle.admit(hd, VideoDownloadPresentation("Renewal", 1), 1)
            assertTrue(controller.execute(attempt.operationId, 2) is VideoDownloadExecutionResult.Retryable)
            wire.primary = "https://fsmvpc.kugou.com/fresh.mp4"
            assertTrue(controller.execute(attempt.operationId, 3) is VideoDownloadExecutionResult.Retryable)
            assertTrue(opened.contains(wire.primary))
            assertTrue(controller.execute(attempt.operationId, 4) is VideoDownloadExecutionResult.TerminalFailure)
            assertEquals(3, wire.sourceCalls)
            val failed = repository.getAttemptByOperationId(attempt.operationId)!!
            assertTrue(failed.failureDetail!!.contains("ECONNRESET"))
            assertFalse(failed.failureDetail.contains("AccessDenied"))
            assertFalse("A failed Lite transfer must not persist raw Source URLs", disk.read()!!.contains("https://"))
            reset = false
            val manager = VideoDownloadLibraryOwner(
                RepositoryVideoDownloadLibraryRuntime(repository), VideoDownloadLibraryProjector(VideoDownloadAssetInspector { error("No completed record") }),
                object : VideoDownloadLibraryCommands {
                    override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) = error("Unexpected pause")
                    override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = Unit
                    override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
                        assertEquals(attempt.operationId, operationId)
                        lifecycle.prepareExplicitLiteRetry(attempt.managedVideoDownloadId, 5)
                        return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
                    }
                    override fun cancel(operationId: VideoDownloadOperationId) = error("Unexpected cancel")
                }, Dispatchers.Unconfined,
            )
            manager.refresh()
            manager.resume(attempt.operationId)
            assertNull((manager.state as VideoDownloadLibraryState.Content).activeRows.single().commandNotice)
            val completed = controller.resume(attempt.operationId, 5)
            assertTrue(completed is VideoDownloadExecutionResult.Completed)
            assertEquals(4, wire.sourceCalls)
            assertEquals(5, wire.behaviors.size)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun transportFailureRemainsNetworkAndRetryBudgetSurvivesReconstruction() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        wire.failTransport = true
        val failed = adapter.resolve(hd) as VideoSourceResolutionResult.Failure
        assertEquals(VideoSourceResolutionFailure.Transport(RemoteDataError.Network), failed.reason)
        val disk = MemoryVideoDownloadStateFile()
        val root = Files.createTempDirectory("lite-retry").toFile()
        try {
            var repository = AtomicFileVideoDownloadRepository(disk)
            fun controller(): VideoDownloadExecutionController {
                val lifecycle = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(root), adapter, VideoDownloadTransferEngine())
                return VideoDownloadExecutionController(repository, lifecycle, VideoDownloadCoordinator(repository, Publisher()))
            }
            val lifecycle = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(root), adapter, VideoDownloadTransferEngine())
            val attempt = lifecycle.admit(hd, VideoDownloadPresentation("Fixture", 1), 1)
            assertTrue(controller().execute(attempt.operationId, 2) is VideoDownloadExecutionResult.Retryable)
            repository = AtomicFileVideoDownloadRepository(disk)
            assertTrue(controller().execute(attempt.operationId, 3) is VideoDownloadExecutionResult.Retryable)
            assertTrue(controller().execute(attempt.operationId, 4) is VideoDownloadExecutionResult.TerminalFailure)
            val calls = wire.requests.size
            controller().execute(attempt.operationId, 5)
            assertEquals(calls, wire.requests.size)
            assertTrue(controller().resume(attempt.operationId, 6) is VideoDownloadExecutionResult.TerminalFailure)
            assertEquals(calls, wire.requests.size)
            assertTrue(repository.getAttemptByOperationId(attempt.operationId)!!.failureDetail!!.contains("Network"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun fastFailedRetryReturningToSamePhaseDoesNotDisableTheNextManagerRetry() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val runtime = Runtime(repository, adapter)
        val attempt = runtime.admit(wire.hd(adapter), VideoDownloadPresentation("Retry", 1), 1)
        val failed = attempt.copy(phase = VideoDownloadAttemptPhase.FailedSource, failureDetail = "AccessDenied")
        repository.replaceAttempt(attempt.managedVideoDownloadId, failed)
        var requests = 0
        val manager = VideoDownloadLibraryOwner(
            RepositoryVideoDownloadLibraryRuntime(repository), VideoDownloadLibraryProjector(VideoDownloadAssetInspector { error("No completed record") }),
            object : VideoDownloadLibraryCommands {
                override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) = error("Unexpected pause")
                override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = Unit
                override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
                    requests++
                    val before = repository.getAttemptByOperationId(operationId)!!
                    repository.replaceAttempt(before.managedVideoDownloadId, before.copy(updatedAtEpochMillis = requests + 1L))
                    return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
                }
                override fun cancel(operationId: VideoDownloadOperationId) = error("Unexpected cancel")
            }, Dispatchers.Unconfined,
        )
        manager.refresh()
        manager.resume(attempt.operationId)
        assertNull((manager.state as VideoDownloadLibraryState.Content).activeRows.single().commandNotice)
        manager.resume(attempt.operationId)
        assertEquals(2, requests)
    }

    @Test
    fun revocationBetweenResolutionAndTransferPreflightOpensNothing() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        var opens = 0
        val engine = VideoDownloadTransferEngine(object : com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long): com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse {
                opens++
                return com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse(
                    200, java.io.ByteArrayInputStream(ByteArray(32)), 32, null, null, null,
                )
            }
        })
        val runtime = VideoDownloadTransferRuntime(adapter, engine)
        val descriptor = (runtime.resolveDescriptor(hd) as VideoDownloadResolvedDescriptorResult.Success).source
        assertTrue(descriptor.isCurrentAuthority())

        wire.authority = null

        val root = Files.createTempDirectory("lite-authority-preflight").toFile()
        try {
            val result = runtime.transferResolved(descriptor, File(root, "partial"))
            assertTrue(result is VideoDownloadTransferResult.Failed)
            assertEquals(0, opens)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun revocationAfterPreflightBeforePrimaryOpenOpensNothing() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        var opens = 0
        val engine = VideoDownloadTransferEngine(object : com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long): com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse {
                opens++
                return com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse(
                    200, java.io.ByteArrayInputStream(ByteArray(32)), 32, null, null, null,
                )
            }
        })
        val runtime = VideoDownloadTransferRuntime(adapter, engine)
        val descriptor = (runtime.resolveDescriptor(hd) as VideoDownloadResolvedDescriptorResult.Success).source

        wire.authorityReads = 0
        wire.onAuthorityRead = { read ->
            if (read == 3) wire.authority = null
        }

        val root = Files.createTempDirectory("lite-authority-open").toFile()
        try {
            val result = runtime.transferResolved(descriptor, File(root, "partial"))
            assertTrue(result is VideoDownloadTransferResult.Failed)
            assertEquals(0, opens)
            assertNull(wire.authority)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun revocationAfterPrimaryOpenPreventsBackupOpen() = runBlocking {
        val wire = Wire()
        val adapter = wire.adapter()
        val hd = wire.hd(adapter)
        val opened = mutableListOf<String>()
        val engine = VideoDownloadTransferEngine(object : com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long): com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse {
                opened += url
                if (opened.size == 1) {
                    wire.authority = null
                    throw java.io.IOException("fixture primary open failure")
                }
                error("Backup transport must not open after Lite authority revocation")
            }
        })
        val runtime = VideoDownloadTransferRuntime(adapter, engine)
        val descriptor = (runtime.resolveDescriptor(hd) as VideoDownloadResolvedDescriptorResult.Success).source

        val root = Files.createTempDirectory("lite-authority-fallback").toFile()
        try {
            val result = runtime.transferResolved(descriptor, File(root, "partial"))
            assertTrue(result is VideoDownloadTransferResult.Failed)
            assertEquals(listOf(wire.primary), opened)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun localHttpProgressPauseRestartRangeFallbackPublicationAndLocalPlayback() = runBlocking {
        for (supportsRange in listOf(true, false)) {
            val ranges = mutableListOf<Long>()
            val bytes = ByteArray(32) { it.toByte() }
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/primary.mp4") { exchange -> exchange.sendResponseHeaders(503, -1); exchange.close() }
            server.createContext("/backup.mp4") { exchange ->
                val start = exchange.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLong() ?: 0L
                ranges += start
                val offset = if (supportsRange) start.toInt() else 0
                if (offset > 0) exchange.responseHeaders.add("Content-Range", "bytes $offset-31/32")
                exchange.sendResponseHeaders(if (offset > 0) 206 else 200, (bytes.size - offset).toLong())
                exchange.responseBody.use { it.write(bytes, offset, bytes.size - offset) }
                exchange.close()
            }
            server.start()
            val root = Files.createTempDirectory("lite-http").toFile()
            try {
                val wire = Wire().apply {
                    primary = "https://fsmvpc.kugou.com/primary.mp4"
                    backup = "https://fsmvpc.kugou.com/backup.mp4"
                }
                val localClient = com.wenking.samoyedmusic.core.transfer.SafeMediaRedirectSupport.defaultTransferClient()
                    .newBuilder()
                    .dns(okhttp3.Dns.SYSTEM)
                    .build()
                val localHttp = com.wenking.samoyedmusic.core.transfer.OkHttpByteRangeTransferTransport(
                    client = localClient,
                    isAllowedInitialUri = { uri -> uri.host == "127.0.0.1" && uri.port == server.address.port },
                )
                val mappedTransport = object : com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport {
                    override fun open(url: String, startByte: Long) = localHttp.open(
                        "http://127.0.0.1:${server.address.port}${java.net.URI(url).rawPath}", startByte,
                    )
                }
                val adapter = wire.adapter()
                val hd = wire.hd(adapter)
                val disk = MemoryVideoDownloadStateFile()
                var repository = AtomicFileVideoDownloadRepository(disk)
                var lifecycle = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(root), adapter, VideoDownloadTransferEngine(transport = mappedTransport, bufferSize = 4))
                val attempt = lifecycle.admit(hd, VideoDownloadPresentation("Local HD", 1), 1)
                val publisher = Publisher()
                var controller = VideoDownloadExecutionController(repository, lifecycle, VideoDownloadCoordinator(repository, publisher))
                var progress = 0L
                val paused = controller.execute(attempt.operationId, 2,
                    command = { if (progress >= 8) ByteTransferCommand.Pause else ByteTransferCommand.Continue },
                    onProgress = { progress = it.bytesTransferred },
                )
                assertEquals(VideoDownloadExecutionResult.RequiresExplicitResume, paused)
                assertTrue(progress in 8L..28L)
                val saved = repository.getAttemptByOperationId(attempt.operationId)!!
                assertEquals(progress, saved.partial!!.bytesStored)
                assertEquals(progress, File(saved.partialPath).length())
                repository = AtomicFileVideoDownloadRepository(disk)
                lifecycle = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(root), adapter, VideoDownloadTransferEngine(transport = mappedTransport, bufferSize = 4))
                controller = VideoDownloadExecutionController(repository, lifecycle, VideoDownloadCoordinator(repository, publisher))
                val completed = (controller.resume(attempt.operationId, 3) as VideoDownloadExecutionResult.Completed).completed
                assertArrayEquals(bytes, publisher.bytes)
                assertEquals(32L, completed.asset.byteSize)
                assertTrue(ranges.contains(progress))
                if (!supportsRange) assertEquals(0L, ranges.last())
                assertEquals(2, wire.sourceCalls)
                val callsBeforeLocal = wire.requests.size
                val local = DownloadedVideoPlaybackRuntime(repository, VideoDownloadAssetInspector {
                    VideoDownloadAssetAvailability.Available(VideoDownloadCurrentAssetMetadata(42, 32, "video/mp4", "fixture.mp4"))
                }).resolve(attempt.operationId) as DownloadedVideoPlaybackResolution.Ready
                assertEquals(completed.asset.contentUri, local.source.contentUri)
                assertEquals(callsBeforeLocal, wire.requests.size)
                val missing = DownloadedVideoPlaybackRuntime(repository, VideoDownloadAssetInspector { VideoDownloadAssetAvailability.Missing }).resolve(attempt.operationId)
                assertEquals(DownloadedVideoPlaybackResolution.Failure(DownloadedVideoPlaybackFailure.AssetMissing), missing)
            } finally { server.stop(0); root.deleteRecursively() }
        }
    }

    private fun owner(runtime: Runtime, adapter: LiteVideoDownloadRepository, scope: CoroutineScope) = VideoDownloadProductOwner(
        relationRepository = VideoRelationRepository { error("Lite must not load Standard relations") },
        runtime = runtime, requestScope = scope, pollingIntervalMillis = null,
        backend = KugouBackend.LITE, liteDownloads = adapter, liteSearchMvHash = SEARCH_HASH,
    )

    internal class Runtime(val repository: VideoDownloadRepository, sources: VideoSourceRepository) : VideoDownloadProductRuntime {
        val scheduled = mutableListOf<VideoDownloadOperationId>()
        val lifecycle = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(Files.createTempDirectory("lite-owner").toFile().apply { deleteOnExit() }), sources, VideoDownloadTransferEngine())
        override fun loadState() = repository.loadState()
        override fun snapshot(operationId: VideoDownloadOperationId) = repository.getOperationSnapshot(operationId)
        override fun admit(rendition: VideoRendition, presentation: VideoDownloadPresentation, nowEpochMillis: Long) = lifecycle.admit(rendition, presentation, nowEpochMillis)
        override fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
            scheduled += operationId
            return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
        }
        override fun scheduleResume(operationId: VideoDownloadOperationId) = schedule(operationId)
        override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) = VideoDownloadExecutionResult.RequiresExplicitResume
        override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = Unit
        override fun cancel(operationId: VideoDownloadOperationId) = VideoDownloadExecutionResult.Cancelled
    }

    internal class Wire {
        var now = 1_800_000_000L
        var authority: LiteVideoRealPlaybackAuthority? = AUTHORITY
        var detailId = ID
        var detailHash = HASH
        var privilegeId = ID
        var privilegeHash = HASH
        var privilegeStatus = 1
        var sourceHash = HASH
        var sourceSize = 32L
        var sourceStatus = 1
        var primary = "https://fsmvpc.kugou.com/primary.mp4"
        var backup = "https://fsmvpc.kugou.com/backup.mp4"
        var denied = false
        var failTransport = false
        var afterSource: () -> Unit = {}
        var authorityReads = 0
        var onAuthorityRead: (Int) -> Unit = {}
        val requests = mutableListOf<Request>()
        val behaviors = mutableListOf<String>()
        val commands = mutableListOf<String?>()
        val sourceHashes = mutableListOf<String?>()
        var sourceCalls = 0
        fun adapter(ioDispatcher: CoroutineDispatcher = Dispatchers.IO) = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider {
                authorityReads += 1
                onAuthorityRead(authorityReads)
                authority
            },
            http = LiteVideoProviderHttpExecutor { request ->
                requests += request
                if (failTransport) throw UnknownHostException("fixture DNS failure")
                val body = when (request.url.encodedPath) {
                    "/v1/video" -> """{"status":1,"error_code":0,"data":[{"video_id":"$detailId","hd_hash":"$detailHash","hd_width":1280,"hd_height":720,"hd_filesize":"32","mkv_sd_hash":"$SEARCH_HASH"}]}"""
                    "/v1/get_video_privilege" -> {
                        val buffer = Buffer(); request.body!!.writeTo(buffer)
                        val json = com.google.gson.JsonParser.parseString(buffer.readUtf8()).asJsonObject
                        behaviors += json["behavior"].asString
                        """{"status":1,"error_code":0,"data":[{"id":$privilegeId,"hash":"$privilegeHash","status":$privilegeStatus,"privilege":${if (denied) 4 else 0},"level":0,"pay_type":0,"sale_mode":0,"fail_process":0,"cid":0,"prices":{"rgl":0},"relate_goods":[],"info":{"filesize":32}}]}"""
                    }
                    "/v2/interface/index" -> {
                        sourceCalls++; commands += request.url.queryParameter("cmd"); sourceHashes += request.url.queryParameter("hash")
                        afterSource()
                        """{"status":$sourceStatus,"privileges":{"${sourceHash.lowercase()}":0},"data":{"${sourceHash.lowercase()}":{"filesize":"$sourceSize","downurl":"$primary","backupdownurl":${if (backup.isBlank()) "[]" else "[\"$backup\"]"}}}}"""
                    }
                    else -> error("Unexpected Provider request: ${request.url.encodedPath}")
                }
                LiteVideoProviderHttpResponse(200, body)
            }, clockSeconds = { now }, ioDispatcher = ioDispatcher,
        )
        suspend fun hd(adapter: LiteVideoDownloadRepository) =
            (adapter.loadOptions(VIDEO.remoteRef, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.rendition.providerHash == HASH }.rendition
    }

    private class Publisher : VideoDownloadPublisher {
        var bytes = byteArrayOf()
        private val asset = VideoOwnedMediaStoreAsset("external_primary", 42, "content://media/external_primary/video/media/42")
        override fun createPending(intent: VideoDownloadPublicationIntent) = asset
        override fun findPending(intent: VideoDownloadPublicationIntent) = VideoDownloadPendingLookup.None
        override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long { bytes = privatePartial.readBytes(); return bytes.size.toLong() }
        override fun finalizePending(asset: VideoOwnedMediaStoreAsset, intent: VideoDownloadPublicationIntent, byteSize: Long) = VideoPublishedAsset(asset.volumeName, 42, asset.contentUri, byteSize)
        override fun delete(asset: VideoOwnedMediaStoreAsset) = true
    }

    internal companion object {
        const val ID = "448812"
        val HASH = "a1".repeat(16)
        val SEARCH_HASH = "b2".repeat(16)
        val VIDEO = Video(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, ID), "Fixture MV", 1)
        val AUTHORITY = LiteVideoRealPlaybackAuthority(
            LiteVideoDeviceContext(LiteVideoBackend.LITE, LiteVideoContextKind.REGISTERED_LITE_529, LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND, "1234567890123456", "fixture-dfid-registered"),
            "fixture-namespace", 1, "fixture-install", 1,
        )
    }
}
