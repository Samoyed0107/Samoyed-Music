package com.wenking.samoyedmusic.feature.video.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvHash
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvId
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoAuthenticatedExchange
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoAuthenticatedOperation
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoContextKind
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoDeviceContext
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpExecutor
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthority
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPrivilegeResponseParser
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import com.wenking.samoyedmusic.data.remote.kugou.liteVideoAuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import com.wenking.samoyedmusic.feature.video.download.library.RepositoryVideoDownloadLibraryRuntime
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetInspector
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryCommands
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryOwner
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryProjector
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadPlatformRoute
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteMvQ01ToQ09AndUiRetryTest {
    @Test
    fun q01FiveWayPrivilegeClassificationCoversVipCopyrightAnonAndRetryableUnknown() = runBlocking {
        // 1. Authenticated VIP status=1 privilege=8 -> admitted cleanly
        val vipRepo = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider {
                registeredAuthority(unionStatus = 200, privStatus = 1, privCode = 8, failProcess = 0)
            },
        )
        val vipOptions = requireSuccess(vipRepo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
        assertTrue(vipOptions.single { it.label == "超清" }.enabled)
        assertEquals(RemoteDataResult.Success(Unit), vipRepo.authorize(vipOptions.single { it.label == "超清" }.rendition))

        // 2. Copyright denied privilege=4 -> disabled (AccessDenied)
        val copyrightRepo = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider {
                registeredAuthority(unionStatus = 200, privStatus = 1, privCode = 4, failProcess = 0)
            },
        )
        val copyOption = requireSuccess(copyrightRepo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
            .single { it.label == "超清" }
        assertFalse(copyOption.enabled)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AccessDenied), copyrightRepo.authorize(copyOption.rendition))

        // 3. Anonymous (no authenticatedContext, registered R6 endpoint profile) privilege=8 -> AccessDenied; status=0 -> AccessDenied
        val anonPrivRepo = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider { registeredUnauthenticatedAuthority() },
            http = fixedPrivilegeHttp(status = 1, privilege = 8, failProcess = 0),
        )
        val anonOption = requireSuccess(anonPrivRepo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
            .single { it.label == "超清" }
        assertFalse(anonOption.enabled)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AccessDenied), anonPrivRepo.authorize(anonOption.rendition))

        val statusZeroRepo = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider {
                registeredAuthority(unionStatus = 200, privStatus = 0, privCode = 10, failProcess = 4)
            },
        )
        val statusZeroOption = requireSuccess(statusZeroRepo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
            .single { it.label == "超清" }
        assertFalse("Explicit status=0 denial must remain disabled even when fail_process!=0", statusZeroOption.enabled)
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.AccessDenied),
            statusZeroRepo.authorize(hdRendition().copy(liteSearchMvHash = SEARCH_HASH)),
        )

        // 4. Q09 unknown privilege tuple (status=8, fail_process=1) -> UnverifiedRetryable (InvalidResponse, retryable!)
        val unknownRepo = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider {
                registeredAuthority(unionStatus = 200, privStatus = 8, privCode = 10, failProcess = 1)
            },
        )
        val options = requireSuccess(unknownRepo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
        val unknownHd = options.single { it.label == "超清" }
        assertTrue("Unknown Q09 state must remain selectable to attempt authorization", unknownHd.enabled)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), unknownRepo.authorize(unknownHd.rendition))
        assertEquals(
            VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.Transport(RemoteDataError.InvalidResponse)),
            unknownRepo.resolve(unknownHd.rendition),
        )
    }

    @Test
    fun q03MembershipVipHintCachesAcrossRolesSurvivesNon401AndFailsClosedOn401() {
        val unionCalls = AtomicInteger()
        val seenVipFlags = mutableListOf<Int?>()
        val executor = AuthenticatedRequestExecutor { request ->
            if (request.endpoint.contains("union_vip")) {
                unionCalls.incrementAndGet()
                AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":12345,"vip_type":6,"is_vip":1}}""")
            } else {
                seenVipFlags += request.query["vip"]?.toIntOrNull()
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"id":$MV_ID,"hash":"$HD_HASH","status":1,"privilege":8,"prices":{},"relate_goods":[],"trans_param":{},"info":{}}]}""",
                )
            }
        }
        val authContext = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "12345"),
            sessionGeneration = SessionGeneration(1L, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("12345678901234567890", "uuid", "DFID123456789", "lite"),
            executor = executor,
            sessionNamespace = KugouSessionNamespace.LITE,
        )

        repeat(4) {
            val response = LiteVideoAuthenticatedExchange(
                context = authContext,
                request = liteVideoAuthenticatedRequest(
                    operation = LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE,
                    id = MV_ID,
                    hash = HD_HASH,
                ),
            ).execute()
            assertEquals(200, response.statusCode)
        }
        assertEquals("VIP hint should only be fetched once inside 60s TTL", 1, unionCalls.get())
        assertEquals(listOf(6, 6, 6, 6), seenVipFlags)

        // Non-401 error falls back cleanly (vip omitted), while 401 fails closed with 401
        val executor503 = AuthenticatedRequestExecutor { req ->
            if (req.endpoint.contains("union_vip")) AuthenticatedResponse(503, "{}")
            else AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":[]}""")
        }
        val res503 = LiteVideoAuthenticatedExchange(
            authContext.copy(executor = executor503),
            liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE, MV_ID, HD_HASH),
        ).execute()
        assertEquals(200, res503.statusCode)

        val executor401 = AuthenticatedRequestExecutor { req ->
            if (req.endpoint.contains("union_vip")) AuthenticatedResponse(401, "{}")
            else error("Must abort on 401 before privilege HTTP call")
        }
        val res401 = LiteVideoAuthenticatedExchange(
            authContext.copy(executor = executor401),
            liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE, MV_ID, HD_HASH),
        ).execute()
        assertEquals(401, res401.statusCode)
    }

    @Test
    fun q04DetailCacheDeduplicatesLoadOptionsAndAuthorizeWhileResolveStaysFresh() = runBlocking {
        val detailCalls = AtomicInteger()
        val sourceCalls = AtomicInteger()
        val authority = registeredUnauthenticatedAuthority()
        val repo = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
            http = LiteVideoProviderHttpExecutor { request ->
                when (request.url.encodedPath) {
                    "/v1/video" -> {
                        detailCalls.incrementAndGet()
                        LiteVideoProviderHttpResponse(200, detailJson(includeHdSize = true))
                    }
                    "/v1/get_video_privilege", "/goodsmstore/v1/get_video_privilege" -> {
                        val hash = requestHash(request) ?: HD_HASH
                        LiteVideoProviderHttpResponse(200, privilegeJson(hash = hash, status = 1, privilege = 0, failProcess = 0))
                    }
                    "/v2/interface/index", "/interface/index" -> {
                        sourceCalls.incrementAndGet()
                        val key = HD_HASH.lowercase()
                        LiteVideoProviderHttpResponse(
                            200,
                            """{"status":1,"privileges":{"$key":0},"data":{"$key":{"filesize":"$HD_SIZE","downurl":"https://fsmvpc.kugou.com/hd.mp4","backupdownurl":[]}}}""",
                        )
                    }
                    else -> error("Unexpected path ${request.url.encodedPath}")
                }
            },
            clockSeconds = { 1_800_000_000L },
        )

        val options = requireSuccess(repo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
        assertEquals(1, detailCalls.get())
        val hd = options.single { it.label == "超清" }.rendition
        assertEquals(RemoteDataResult.Success(Unit), repo.authorize(hd))
        assertEquals("authorize within 15s should reuse cached detail", 1, detailCalls.get())

        val resolved = repo.resolve(hd)
        assertTrue("Expected Success but got $resolved", resolved is VideoSourceResolutionResult.Success)
        assertEquals("resolve must bypass detail cache and fetch fresh evidence", 2, detailCalls.get())
        assertEquals(1, sourceCalls.get())
    }

    @Test
    fun q05MultiRowPrivilegeSelectsUniqueMatchingHashAndRejectsDuplicates() {
        val parser = LiteVideoRealPrivilegeResponseParser()
        val idObj = LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF, MV_ID)
        val otherHash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val multi = """{"status":1,"error_code":0,"data":[{"id":0,"hash":"$otherHash","status":1,"privilege":0,"prices":{},"relate_goods":[],"trans_param":{},"info":{}},{"id":0,"hash":"$HD_HASH","status":1,"privilege":8,"prices":{},"relate_goods":[],"trans_param":{},"info":{}}]}"""
        val parsed = parser.parse(
            multi,
            detailJson(includeHdSize = true),
            idObj,
            LiteSearchMvHash(LiteVideoBackend.LITE, SEARCH_HASH),
            LiteVideoRenditionRole.Mp4Hd,
        )
        assertTrue("Unique matching row in multi-row data should parse cleanly", parsed is RemoteDataResult.Success)
        assertEquals(8, (parsed as RemoteDataResult.Success).value.privilege)

        val duplicateMatching = """{"status":1,"error_code":0,"data":[{"id":$MV_ID,"hash":"$HD_HASH","status":1,"privilege":8,"prices":{},"relate_goods":[],"trans_param":{},"info":{}},{"id":$MV_ID,"hash":"$HD_HASH","status":1,"privilege":8,"prices":{},"relate_goods":[],"trans_param":{},"info":{}}]}"""
        assertTrue(
            parser.parse(duplicateMatching, detailJson(includeHdSize = true), idObj, LiteSearchMvHash(LiteVideoBackend.LITE, SEARCH_HASH), LiteVideoRenditionRole.Mp4Hd)
                is RemoteDataResult.Failure,
        )
    }

    @Test
    fun q06NullExpectedSizeLearnsHttp200TotalIntoCompleteAndRejectsPrematureEof() = runBlocking {
        val bytes = ByteArray(24) { (it + 1).toByte() }
        var truncateResponse = false
        val root = Files.createTempDirectory("q06-null-size").toFile()
        try {
            val disk = MemoryVideoDownloadStateFile()
            val repository = AtomicFileVideoDownloadRepository(disk)
            val authority = registeredUnauthenticatedAuthority()
            val unknownSizeRepo = LiteVideoDownloadRepository(
                authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
                http = LiteVideoProviderHttpExecutor { request ->
                    when (request.url.encodedPath) {
                        "/v1/video" -> LiteVideoProviderHttpResponse(200, detailJson(includeHdSize = false))
                        "/v1/get_video_privilege", "/goodsmstore/v1/get_video_privilege" -> {
                            val hash = requestHash(request) ?: HD_HASH
                            LiteVideoProviderHttpResponse(200, privilegeJson(hash = hash, status = 1, privilege = 0, failProcess = 0, includeSize = false))
                        }
                        else -> {
                            val key = HD_HASH.lowercase()
                            LiteVideoProviderHttpResponse(
                                200,
                                """{"status":1,"privileges":{"$key":0},"data":{"$key":{"downurl":"https://fsmvpc.kugou.com/unknown-size.mp4","backupdownurl":[]}}}""",
                            )
                        }
                    }
                },
            )
            val rendition = requireSuccess(unknownSizeRepo.loadOptions(VIDEO.remoteRef, SEARCH_HASH))
                .single { it.label == "超清" }.rendition
            assertNull(rendition.filesize)

            val transport = object : ByteRangeTransferTransport {
                override fun open(url: String, startByte: Long): ByteRangeTransferResponse {
                    val payload = if (truncateResponse) bytes.copyOf(10) else bytes
                    return ByteRangeTransferResponse(
                        statusCode = 200,
                        input = ByteArrayInputStream(payload),
                        contentLength = bytes.size.toLong(),
                        contentRangeStart = null,
                    )
                }
            }
            val lifecycle = VideoDownloadLifecycleCoordinator(
                repository = repository,
                storageLayout = VideoDownloadStorageLayout(root),
                sourceRepository = unknownSizeRepo,
                transferEngine = VideoDownloadTransferEngine(transport = transport, bufferSize = 8),
            )
            val attempt = lifecycle.admit(rendition, VideoDownloadPresentation("Null Size MV", 120_000L), 1L)
            assertNull(attempt.identity.expectedTotalBytes)

            // Premature EOF fails cleanly instead of completing truncated file
            truncateResponse = true
            val premature = lifecycle.execute(attempt.managedVideoDownloadId, rendition, 2L) as VideoDownloadTransferAttemptResult.Transfer
            assertTrue("Truncated transfer must fail cleanly: $premature", premature.result is VideoDownloadTransferResult.Failed)

            // Full 200 transfer learns Content-Length (24) and rekeys attempt to TransferBytesComplete
            truncateResponse = false
            lifecycle.prepareExplicitLiteRetry(attempt.managedVideoDownloadId, 3L)
            lifecycle.resume(attempt.managedVideoDownloadId, 3L)
            val completed = lifecycle.execute(attempt.managedVideoDownloadId, rendition, 4L) as VideoDownloadTransferAttemptResult.Transfer
            assertTrue("Full transfer with null initial size must complete: $completed", completed.result is VideoDownloadTransferResult.BytesComplete)
            val finalAttempt = repository.getAttemptByOperationId(attempt.operationId)!!
            assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete, finalAttempt.phase)
            assertEquals(24L, finalAttempt.identity.expectedTotalBytes)
            assertEquals(24L, finalAttempt.partial?.expectedTotalBytes)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun stageGStuckTaskRetryWorksForStandardAndLiteAndFailedPublishAndQ09Owner() = runBlocking {
        val projector = VideoDownloadLibraryProjector(VideoDownloadAssetInspector { error("Unused") })
        val disk = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(disk)
        val root = Files.createTempDirectory("retry-stageg").toFile()
        try {
            val lifecycle = VideoDownloadLifecycleCoordinator(
                repository = repository,
                storageLayout = VideoDownloadStorageLayout(root),
                sourceRepository = { error("Unused") },
                transferEngine = VideoDownloadTransferEngine(),
            )
            val scheduledResumes = mutableListOf<VideoDownloadOperationId>()
            val cases = listOf(
                KugouBackend.STANDARD to VideoDownloadAttemptPhase.FailedSource,
                KugouBackend.STANDARD to VideoDownloadAttemptPhase.FailedTransfer,
                KugouBackend.LITE to VideoDownloadAttemptPhase.FailedPublish,
            )
            for ((index, pair) in cases.withIndex()) {
                val (backend, phase) = pair
                val rendition = hdRendition(backend = backend, suffix = "0$index")
                val admitted = lifecycle.admit(rendition, VideoDownloadPresentation("Retry Case $index", 120_000L), index + 1L)
                repository.replaceAttempt(
                    admitted.managedVideoDownloadId,
                    admitted.copy(phase = phase, failureDetail = "simulated failure"),
                )
            }
            val state = projector.project(repository.loadState()) as VideoDownloadLibraryState.Content
            assertEquals(3, state.activeRows.size)

            val owner = VideoDownloadLibraryOwner(
                runtime = RepositoryVideoDownloadLibraryRuntime(repository),
                projector = projector,
                commands = object : VideoDownloadLibraryCommands {
                    override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) = error("unused")
                    override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = Unit
                    override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
                        scheduledResumes += operationId
                        return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
                    }
                    override fun cancel(operationId: VideoDownloadOperationId) = error("unused")
                },
                ioDispatcher = Dispatchers.Unconfined,
            )
            owner.refresh()
            state.activeRows.forEach { row -> owner.resume(row.operationId) }
            assertEquals("Standard FailedSource/FailedTransfer & Lite FailedPublish must all schedule retry", 3, scheduledResumes.size)

            // Q09 canRetryOptions on Unknown failure in VideoDownloadProductOwner
            var q09Authority = registeredAuthority(unionStatus = 200, privStatus = 8, privCode = 10, failProcess = 1)
            val unknownAuthRepo = LiteVideoDownloadRepository(
                authorityProvider = LiteVideoRealPlaybackAuthorityProvider { q09Authority },
            )
            val productRepo = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
            val productRuntime = object : VideoDownloadProductRuntime {
                override fun loadState() = productRepo.loadState()
                override fun snapshot(operationId: VideoDownloadOperationId) = productRepo.getOperationSnapshot(operationId)
                override fun admit(rendition: VideoRendition, presentation: VideoDownloadPresentation, nowEpochMillis: Long) = error("unused")
                override fun schedule(operationId: VideoDownloadOperationId) = VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
                override fun scheduleResume(operationId: VideoDownloadOperationId) = schedule(operationId)
                override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) = error("unused")
                override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = Unit
                override fun cancel(operationId: VideoDownloadOperationId) = VideoDownloadExecutionResult.Cancelled
            }
            val productOwner = VideoDownloadProductOwner(
                relationRepository = VideoRelationRepository { error("Unused") },
                runtime = productRuntime,
                requestScope = this,
                pollingIntervalMillis = null,
                backend = KugouBackend.LITE,
                liteDownloads = unknownAuthRepo,
                liteSearchMvHash = SEARCH_HASH,
            )
            productOwner.open(VIDEO, null).join()
            productOwner.download().join()
            productOwner.selectRendition(productOwner.state.options.single { it.label == "超清" }).join()
            assertEquals(VideoDownloadProductPhase.Error, productOwner.state.phase)
            assertTrue(productOwner.canRetryOptions)
            q09Authority = registeredAuthority(unionStatus = 200, privStatus = 1, privCode = 8, failProcess = 0)
            productOwner.refresh().join()
            assertEquals(VideoDownloadProductPhase.Available, productOwner.state.phase)
            assertTrue(productOwner.state.options.single { it.label == "超清" }.enabled)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun <T> requireSuccess(result: RemoteDataResult<T>): T {
        assertTrue("Expected Success but got $result", result is RemoteDataResult.Success)
        return (result as RemoteDataResult.Success<T>).value
    }

    private fun registeredUnauthenticatedAuthority() = LiteVideoRealPlaybackAuthority(
        deviceContext = LiteVideoDeviceContext(
            LiteVideoBackend.LITE,
            LiteVideoContextKind.REGISTERED_LITE_529,
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            "1234567890123456",
            "DFID123456789",
        ),
        namespace = "lite",
        namespaceEpoch = 1L,
        credentialSubject = "anon",
        credentialEpoch = 1L,
    )

    private fun registeredAuthority(
        unionStatus: Int,
        privStatus: Int,
        privCode: Int,
        failProcess: Int,
    ): LiteVideoRealPlaybackAuthority {
        val ctx = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "12345"),
            sessionGeneration = SessionGeneration(1L, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("1234567890123456", "uuid", "DFID123456789", "lite"),
            executor = AuthenticatedRequestExecutor { request ->
                if (request.endpoint.contains("union_vip")) {
                    if (unionStatus == 200) {
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":12345,"vip_type":6,"is_vip":1}}""")
                    } else {
                        AuthenticatedResponse(unionStatus, "{}")
                    }
                } else {
                    when (request.query["operation"]) {
                        "DETAIL" -> AuthenticatedResponse(200, detailJson(includeHdSize = true))
                        "DOWNLOAD_PRIVILEGE" -> {
                            val hash = request.query["hash"] ?: HD_HASH
                            AuthenticatedResponse(200, privilegeJson(hash, privStatus, privCode, failProcess))
                        }
                        "DOWNLOAD_SOURCE" -> {
                            val key = (request.query["hash"] ?: HD_HASH).lowercase()
                            AuthenticatedResponse(
                                200,
                                """{"status":1,"privileges":{"$key":0},"data":{"$key":{"filesize":"$HD_SIZE","downurl":"https://fsmvpc.kugou.com/$key.mp4","backupdownurl":[]}}}""",
                            )
                        }
                        else -> AuthenticatedResponse(404, "{}")
                    }
                }
            },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        return LiteVideoRealPlaybackAuthority(
            deviceContext = LiteVideoDeviceContext(
                LiteVideoBackend.LITE,
                LiteVideoContextKind.REGISTERED_LITE_529,
                LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                "1234567890123456",
                "DFID123456789",
                ctx,
            ),
            namespace = "lite",
            namespaceEpoch = 1L,
            credentialSubject = "12345",
            credentialEpoch = 1L,
        )
    }

    private fun fixedPrivilegeHttp(status: Int, privilege: Int, failProcess: Int) = LiteVideoProviderHttpExecutor { request ->
        when (request.url.encodedPath) {
            "/v1/video" -> LiteVideoProviderHttpResponse(200, detailJson(includeHdSize = true))
            "/v1/get_video_privilege", "/goodsmstore/v1/get_video_privilege" -> {
                val hash = requestHash(request) ?: HD_HASH
                LiteVideoProviderHttpResponse(200, privilegeJson(hash, status, privilege, failProcess))
            }
            else -> LiteVideoProviderHttpResponse(404, "{}")
        }
    }

    private fun requestHash(request: okhttp3.Request): String? {
        val body = request.body ?: return null
        val buffer = okio.Buffer()
        body.writeTo(buffer)
        return runCatching {
            JsonParser.parseString(buffer.readUtf8()).asJsonObject
                .getAsJsonArray("resource")[0].asJsonObject["hash"].asString
        }.getOrNull()
    }

    private fun detailJson(includeHdSize: Boolean): String {
        val hdSizeField = if (includeHdSize) ""","hd_filesize":"$HD_SIZE"""" else ""
        return """{"status":1,"error_code":0,"data":[{"video_id":"$MV_ID","video_name":"Q01 Fixture","author_name":"Singer","timelength":120000,"sd_hash":"$SD_HASH","sd_width":640,"sd_height":360,"sd_bitrate":800000,"sd_filesize":"$SD_SIZE","hd_hash":"$HD_HASH","hd_width":1280,"hd_height":720,"hd_bitrate":1600000$hdSizeField,"mkv_sd_hash":"$SEARCH_HASH"}]}"""
    }

    private fun privilegeJson(
        hash: String = HD_HASH,
        status: Int,
        privilege: Int,
        failProcess: Int,
        includeSize: Boolean = true,
    ): String {
        val size = if (hash.equals(SD_HASH, ignoreCase = true)) SD_SIZE else HD_SIZE
        val sizeJson = if (includeSize) ""","filesize":$size""" else ""
        return """{"status":1,"error_code":0,"data":[{"id":$MV_ID,"hash":"$hash","status":$status,"privilege":$privilege,"level":3,"pay_type":0,"sale_mode":0,"fail_process":$failProcess,"cid":1,"prices":{},"relate_goods":[],"trans_param":{},"info":{"bitrate":1600000$sizeJson}}]}"""
    }

    private fun hdRendition(backend: KugouBackend = KugouBackend.LITE, suffix: String = "18") = VideoRendition(
        videoRef = VIDEO.remoteRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = 1280,
        height = 720,
        bitrate = 1_600_000L,
        filesize = HD_SIZE,
        providerHash = HD_HASH.dropLast(2) + suffix,
        containerFamily = "mp4",
        backend = backend,
    )

    private companion object {
        const val MV_ID = "117613"
        const val SEARCH_HASH = "9DC24F0A2633F6E451389549B9C5EE87"
        const val SD_HASH = "9B1F32C55F9774501794213C09168A00"
        const val HD_HASH = "3B1F32C55F9774501794213C09168A18"
        const val SD_SIZE = 1024L
        const val HD_SIZE = 2048L
        val VIDEO = Video(
            remoteRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, MV_ID),
            title = "Q01 Fixture",
            durationMs = 120_000L,
            artistDisplayNames = listOf("Singer"),
        )
    }
}
