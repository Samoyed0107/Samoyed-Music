package com.wenking.samoyedmusic.feature.video.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoContextKind
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoDeviceContext
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpExecutor
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthority
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoDownloadSecondRenditionTest {
    @Test
    fun sameNativeMvIdProjectsExactIndependentSdAndHdRenditions() = runBlocking {
        val wire = Wire()
        val repository = wire.repository()

        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value

        assertEquals(listOf("HD", "SD", "SQ", "RQ"), options.map { it.label })
        val hd = options.single { it.label == "HD" }
        val sd = options.single { it.label == "SD" }
        assertTrue(hd.enabled)
        assertTrue(sd.enabled)
        assertFalse(options.single { it.label == "SQ" }.enabled)
        assertFalse(options.single { it.label == "RQ" }.enabled)

        assertRendition(hd.rendition, "hd", HD_HASH, 1280, 720, HD_SIZE)
        assertRendition(sd.rendition, "sd", SD_HASH, 768, 432, SD_SIZE)
        assertEquals(listOf(HD_HASH, SD_HASH), wire.privilegeHashes)
        assertTrue(wire.behaviors.all { it == "download" })
    }

    @Test
    fun privilegeAdmissionIsIndependentInBothDirections() = runBlocking {
        for ((denied, enabledLabel, disabledLabel) in listOf(
            Triple(HD_HASH, "SD", "HD"),
            Triple(SD_HASH, "HD", "SD"),
        )) {
            val wire = Wire().apply { deniedHashes += denied }
            val options = (wire.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            assertTrue(options.single { it.label == enabledLabel }.enabled)
            val disabled = options.single { it.label == disabledLabel }
            assertFalse(disabled.enabled)
            assertEquals("版权限制，无法下载", disabled.disabledReason)
            val repository = wire.repository()
            val allowed = options.single { it.label == enabledLabel }.rendition
            assertTrue(repository.authorize(allowed) is RemoteDataResult.Success)
            assertTrue(repository.authorize(disabled.rendition) is RemoteDataResult.Failure)
            assertTrue(repository.resolve(allowed) is VideoSourceResolutionResult.Success)
            assertTrue(repository.resolve(disabled.rendition) is VideoSourceResolutionResult.Failure)
            assertEquals(listOf(allowed.providerHash), wire.sourceHashes)
        }
    }

    @Test
    fun roleHashIdentitySizeCodecAndContainerSubstitutionAreRejected() = runBlocking {
        val wire = Wire()
        val repository = wire.repository()
        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        val sd = options.single { it.label == "SD" }.rendition

        val mutations = listOf(
            sd.copy(providerHash = HD_HASH),
            sd.copy(providerTier = "hd"),
            sd.copy(filesize = SD_SIZE + 1),
            sd.copy(width = 769),
            sd.copy(height = 433),
            sd.copy(liteSearchMvHash = "ee".repeat(16)),
            sd.copy(providerTier = "sq"),
            sd.copy(backend = KugouBackend.STANDARD),
            sd.copy(codecFamily = "HEVC_H265"),
            sd.copy(containerFamily = "mkv"),
            sd.copy(videoRef = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Video,
                "998877",
            )),
        )
        for (mutated in mutations) {
            val result = repository.authorize(mutated)
            assertTrue("Expected rejection for $mutated", result is RemoteDataResult.Failure)
            assertTrue(repository.resolve(mutated) is VideoSourceResolutionResult.Failure)
        }
        assertTrue(wire.sourceHashes.isEmpty())
    }

    @Test
    fun sdSelectionUsesSharedOwnerAndRestoresExactDurableIdentityWithoutSourceUrl() = runBlocking {
        val wire = Wire()
        val adapter = wire.repository()
        val disk = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(disk)
        val runtime = LiteVideoDownloadProductionTest.Runtime(repository, adapter)
        val owner = VideoDownloadProductOwner(
            relationRepository = com.wenking.samoyedmusic.feature.video.VideoRelationRepository {
                error("Lite must not query Standard relations")
            },
            runtime = runtime, requestScope = this, pollingIntervalMillis = null,
            backend = KugouBackend.LITE, liteDownloads = adapter, liteSearchMvHash = SEARCH_HASH,
        )
        owner.open(Video(VIDEO, "Two rendition fixture", 1), null).join()
        owner.download().join()
        val sd = owner.state.options.single { it.label == "SD" }
        owner.selectRendition(sd).join()
        val attempt = repository.loadState().activeAttemptsById.values.single()
        assertEquals(listOf(attempt.operationId), runtime.scheduled)
        val restored = AtomicFileVideoDownloadRepository(disk).getAttemptByOperationId(attempt.operationId)!!
        assertEquals(sd.rendition, restored.identity.toVideoRendition())
        assertFalse(disk.read()!!.contains("https://"))
        assertEquals(listOf(HD_HASH, SD_HASH, SD_HASH), wire.privilegeHashes)
        assertTrue(wire.sourceHashes.isEmpty())
    }

    @Test
    fun sdFreshDetailAndAuthorityChangesCannotReachOrAdmitSource() = runBlocking {
        for (stage in listOf("detail", "privilege", "source", "missing")) {
            val wire = Wire()
            val repository = wire.repository()
            val sd = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.label == "SD" }.rendition
            when (stage) {
                "detail" -> wire.sdWidth = 769
                "privilege" -> wire.stalePrivilegeHashes += SD_HASH
                "source" -> wire.staleAfterSource = true
                "missing" -> wire.authority = null
            }
            assertTrue(stage, repository.resolve(sd) is VideoSourceResolutionResult.Failure)
            assertEquals(if (stage == "source") 1 else 0, wire.sourceHashes.size)
        }
    }

    @Test
    fun revokedSdAtOwnerSubmissionCreatesNoAttemptOrSchedule() = runBlocking {
        val wire = Wire()
        val adapter = wire.repository()
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val runtime = LiteVideoDownloadProductionTest.Runtime(repository, adapter)
        val owner = VideoDownloadProductOwner(
            relationRepository = com.wenking.samoyedmusic.feature.video.VideoRelationRepository {
                error("No Standard relation lookup")
            },
            runtime = runtime, requestScope = this, pollingIntervalMillis = null,
            backend = KugouBackend.LITE, liteDownloads = adapter, liteSearchMvHash = SEARCH_HASH,
        )
        owner.open(Video(VIDEO, "Revocation fixture", 1), null).join()
        owner.download().join()
        val sd = owner.state.options.single { it.label == "SD" }
        assertTrue(sd.enabled)
        wire.deniedHashes += SD_HASH
        owner.selectRendition(sd).join()
        assertTrue(repository.loadState().activeAttemptsById.isEmpty())
        assertTrue(runtime.scheduled.isEmpty())
        assertTrue(wire.sourceHashes.isEmpty())
    }

    @Test
    fun restoredSdPauseResumeUsesSharedTransferAndFreshRoleSource() = runBlocking {
        val wire = Wire().apply { sdSize = 32L }
        val adapter = wire.repository()
        val sd = (adapter.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "SD" }.rendition
        val disk = MemoryVideoDownloadStateFile()
        var repository = AtomicFileVideoDownloadRepository(disk)
        val root = java.nio.file.Files.createTempDirectory("lite-sd-resume").toFile()
        var opened = 0
        val engine = VideoDownloadTransferEngine(object : com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long): com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse {
                opened++
                assertTrue(url.contains(SD_HASH))
                assertEquals(0L, startByte)
                return com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse(
                    200, java.io.ByteArrayInputStream(ByteArray(32)), 32, null, null, null,
                )
            }
        })
        fun lifecycle() = VideoDownloadLifecycleCoordinator(repository, VideoDownloadStorageLayout(root), adapter, engine)
        try {
            val first = lifecycle()
            val attempt = first.admit(sd, VideoDownloadPresentation("SD resume fixture", 1), 1)
            first.execute(attempt.managedVideoDownloadId, sd, 2,
                command = { com.wenking.samoyedmusic.core.transfer.ByteTransferCommand.Pause })
            assertEquals(VideoDownloadAttemptPhase.Paused, repository.getAttempt(attempt.managedVideoDownloadId)!!.phase)
            repository = AtomicFileVideoDownloadRepository(disk)
            val restored = repository.getAttemptByOperationId(attempt.operationId)!!
            val second = lifecycle()
            second.resume(restored.managedVideoDownloadId, 3)
            val result = second.execute(restored.managedVideoDownloadId, restored.identity.toVideoRendition(), 4)
            assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
            val transferred = repository.getAttemptByOperationId(attempt.operationId)!!
            assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete, transferred.phase)
            assertEquals(32L, java.io.File(transferred.partialPath).length())
            assertEquals(sd, transferred.identity.toVideoRendition())
            assertEquals(listOf(SD_HASH, SD_HASH), wire.sourceHashes)
            assertEquals(listOf(HD_HASH, SD_HASH, SD_HASH, SD_HASH), wire.privilegeHashes)
            assertEquals(1, opened)
            assertFalse(disk.read()!!.contains("https://"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun missingZeroAndMalformedSdMetadataNeverEnableDownload() = runBlocking {
        for (replacement in listOf("", ",\"sd_filesize\":\"0\"", ",\"sd_filesize\":\"bad\"")) {
            val wire = Wire().apply {
                transformDetail = { it.replace(",\"sd_filesize\":\"$SD_SIZE\"", replacement) }
            }
            when (val result = wire.repository().loadOptions(VIDEO, SEARCH_HASH)) {
                is RemoteDataResult.Success -> assertFalse(result.value.single { it.label == "SD" }.enabled)
                is RemoteDataResult.Failure -> Unit
            }
            assertFalse(wire.privilegeHashes.contains(SD_HASH))
        }
        val missingDimension = Wire().apply {
            transformDetail = { it.replace(",\"sd_height\":432", "") }
        }
        val options = (missingDimension.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertFalse(options.single { it.label == "SD" }.enabled)
        assertFalse(missingDimension.privilegeHashes.contains(SD_HASH))
    }

    @Test
    fun resolveUsesExactRoleSpecificSourceAndFreshPrivilege() = runBlocking {
        val wire = Wire()
        val repository = wire.repository()
        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        val hd = options.single { it.label == "HD" }.rendition
        val sd = options.single { it.label == "SD" }.rendition

        val sdResolved = repository.resolve(sd) as VideoSourceResolutionResult.Success
        assertEquals(SD_SIZE, sdResolved.source.expectedFileSize)
        assertEquals(SD_HASH, wire.sourceHashes.last())
        assertEquals(sd, sdResolved.source.rendition)

        val hdResolved = repository.resolve(hd) as VideoSourceResolutionResult.Success
        assertEquals(HD_SIZE, hdResolved.source.expectedFileSize)
        assertEquals(HD_HASH, wire.sourceHashes.last())
        assertEquals(hd, hdResolved.source.rendition)

        wire.deniedHashes += SD_HASH
        assertTrue(repository.resolve(sd) is VideoSourceResolutionResult.Failure)
        assertTrue(repository.resolve(hd) is VideoSourceResolutionResult.Success)
        assertTrue(wire.behaviors.all { it == "download" })
    }

    @Test
    fun absentFailedStaleAndInvalidSourceRemainDistinctAndFailClosed() = runBlocking {
        val absent = Wire().apply { includeSd = false }
        val absentOptions = (absent.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertTrue(absentOptions.single { it.label == "SD" }.disabledReason!!.contains("暂无"))

        val failed = Wire().apply { failingPrivilegeHashes += SD_HASH }
        val failedOptions = (failed.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertTrue(failedOptions.single { it.label == "HD" }.enabled)
        assertTrue(failedOptions.single { it.label == "SD" }.disabledReason!!.contains("查询失败"))

        val stale = Wire().apply { stalePrivilegeHashes += SD_HASH }
        assertTrue(stale.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)

        val wrongSize = Wire()
        val wrongSizeRepository = wrongSize.repository()
        val sd = ((wrongSizeRepository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "SD" }.rendition)
        wrongSize.sourceSizeOverrides[SD_HASH] = SD_SIZE + 1
        assertTrue(wrongSizeRepository.resolve(sd) is VideoSourceResolutionResult.Failure)

        val wrongContainer = Wire()
        val wrongContainerRepository = wrongContainer.repository()
        val wrongContainerSd = ((wrongContainerRepository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "SD" }.rendition)
        wrongContainer.sourceSuffixOverrides[SD_HASH] = ".m3u8"
        assertTrue(wrongContainerRepository.resolve(wrongContainerSd) is VideoSourceResolutionResult.Failure)
    }

    @Test
    fun sharedAuthorityInvalidatedDuringEitherPrivilegeRejectsEntireBatch() = runBlocking {
        for (hash in listOf(HD_HASH, SD_HASH)) {
            for (unregister in listOf(false, true)) {
                val wire = Wire().apply {
                    invalidatingHashes += hash
                    unregisterOnInvalidation = unregister
                }
                assertTrue(wire.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)
                assertEquals(if (hash == HD_HASH) listOf(HD_HASH) else listOf(HD_HASH, SD_HASH), wire.privilegeHashes)
            }
        }
    }

    @Test
    fun finalBatchAuthorityCheckRejectsExpiredPrivileges() = runBlocking {
        val wire = Wire().apply { invalidateAtFinalBatchCheck = true }
        assertTrue(wire.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)
        assertEquals(listOf(HD_HASH, SD_HASH), wire.privilegeHashes)
    }

    @Test
    fun staleBatchNeverReachesSelectableOwnerOrSchedule() = runBlocking {
        val wire = Wire().apply { invalidatingHashes += SD_HASH }
        val adapter = wire.repository()
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val runtime = LiteVideoDownloadProductionTest.Runtime(repository, adapter)
        val owner = VideoDownloadProductOwner(
            relationRepository = com.wenking.samoyedmusic.feature.video.VideoRelationRepository {
                error("No Standard relation lookup")
            },
            runtime = runtime, requestScope = this, pollingIntervalMillis = null,
            backend = KugouBackend.LITE, liteDownloads = adapter, liteSearchMvHash = SEARCH_HASH,
        )
        owner.open(Video(VIDEO, "Expired authority", 1), null).join()
        assertTrue(owner.state.options.none { it.enabled })
        owner.download().join()
        assertTrue(repository.loadState().activeAttemptsById.isEmpty())
        assertTrue(runtime.scheduled.isEmpty())
        assertTrue(wire.sourceHashes.isEmpty())
    }

    private fun assertRendition(
        rendition: VideoRendition,
        tier: String,
        hash: String,
        width: Int,
        height: Int,
        size: Long,
    ) {
        assertEquals(VIDEO, rendition.videoRef)
        assertEquals(KugouBackend.LITE, rendition.backend)
        assertEquals(tier, rendition.providerTier)
        assertEquals(hash, rendition.providerHash)
        assertEquals(width, rendition.width)
        assertEquals(height, rendition.height)
        assertEquals(size, rendition.filesize)
        assertEquals("AVC_H264", rendition.codecFamily)
        assertEquals("mp4", rendition.containerFamily)
        assertEquals(SEARCH_HASH, rendition.liteSearchMvHash)
    }

    private class Wire {
        var authority: LiteVideoRealPlaybackAuthority? = AUTHORITY
        var includeSd = true
        var sdSize = SD_SIZE
        var sdWidth = 768
        var staleAfterSource = false
        var transformDetail: (String) -> String = { it }
        val deniedHashes = mutableSetOf<String>()
        val failingPrivilegeHashes = mutableSetOf<String>()
        val stalePrivilegeHashes = mutableSetOf<String>()
        val invalidatingHashes = mutableSetOf<String>()
        var unregisterOnInvalidation = false
        var invalidateAtFinalBatchCheck = false
        var checksAfterSecondPrivilege = 0
        val privilegeHashes = mutableListOf<String>()
        val sourceHashes = mutableListOf<String>()
        val behaviors = mutableListOf<String>()
        val sourceSizeOverrides = mutableMapOf<String, Long>()
        val sourceSuffixOverrides = mutableMapOf<String, String>()

        fun repository() = LiteVideoDownloadRepository(
            authorityProvider = LiteVideoRealPlaybackAuthorityProvider {
                if (invalidateAtFinalBatchCheck && privilegeHashes.size == 2 &&
                    ++checksAfterSecondPrivilege == 2
                ) authority = AUTHORITY.copy(credentialEpoch = AUTHORITY.credentialEpoch + 1)
                authority
            },
            http = LiteVideoProviderHttpExecutor { request ->
                val body = when (request.url.encodedPath) {
                    "/v1/video" -> transformDetail(detailBody())
                    "/v1/get_video_privilege" -> {
                        val buffer = Buffer()
                        requireNotNull(request.body).writeTo(buffer)
                        val json = JsonParser.parseString(buffer.readUtf8()).asJsonObject
                        val hash = json["resource"].asJsonArray[0].asJsonObject["hash"].asString
                        privilegeHashes += hash
                        behaviors += json["behavior"].asString
                        if (hash in failingPrivilegeHashes) throw UnknownHostException("fixture privilege failure")
                        val response = privilegeBody(hash)
                        if (hash in stalePrivilegeHashes) {
                            authority = AUTHORITY.copy(credentialEpoch = AUTHORITY.credentialEpoch + 1)
                        }
                        if (hash in invalidatingHashes) {
                            authority = if (unregisterOnInvalidation) null else
                                AUTHORITY.copy(credentialEpoch = AUTHORITY.credentialEpoch + 1)
                        }
                        response
                    }
                    "/v2/interface/index" -> {
                        val hash = requireNotNull(request.url.queryParameter("hash"))
                        assertEquals("123", request.url.queryParameter("cmd"))
                        assertEquals("mp4", request.url.queryParameter("ext"))
                        val query = request.url.queryParameterNames.filter { it != "signature" }
                            .associateWith { requireNotNull(request.url.queryParameter(it)) }
                        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(query), request.url.queryParameter("signature"))
                        sourceHashes += hash
                        if (staleAfterSource) authority = AUTHORITY.copy(credentialEpoch = 2)
                        sourceBody(hash)
                    }
                    else -> error("Unexpected Provider request: ${request.url.encodedPath}")
                }
                LiteVideoProviderHttpResponse(200, body)
            },
            clockSeconds = { 1_800_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )

        private fun detailBody(): String {
            val sd = if (includeSd) {
                ""","sd_hash":"$SD_HASH","sd_width":$sdWidth,"sd_height":432,"sd_bitrate":700000,"sd_filesize":"$sdSize""""
            } else {
                ""
            }
            return """{"status":1,"error_code":0,"data":[{"video_id":"$ID","hd_hash":"$HD_HASH","hd_width":1280,"hd_height":720,"hd_bitrate":1400000,"hd_filesize":"$HD_SIZE"$sd,"mkv_sd_hash":"$SEARCH_HASH"}]}"""
        }

        private fun privilegeBody(hash: String): String {
            val denied = hash in deniedHashes
            val size = when (hash) {
                HD_HASH -> HD_SIZE
                SD_HASH -> sdSize
                else -> error("Unexpected privilege hash $hash")
            }
            return """{"status":1,"error_code":0,"data":[{"id":$ID,"hash":"$hash","status":1,"privilege":${if (denied) 4 else 0},"level":0,"pay_type":0,"sale_mode":0,"fail_process":0,"cid":0,"prices":{"rgl":0},"relate_goods":[],"info":{"filesize":$size}}]}"""
        }

        private fun sourceBody(hash: String): String {
            val expected = when (hash) {
                HD_HASH -> HD_SIZE
                SD_HASH -> sdSize
                else -> error("Unexpected source hash $hash")
            }
            val size = sourceSizeOverrides[hash] ?: expected
            val suffix = sourceSuffixOverrides[hash] ?: ".mp4"
            val key = hash.lowercase()
            return """{"status":1,"privileges":{"$key":0},"data":{"$key":{"filesize":"$size","downurl":"https://fixture.invalid/$key$suffix","backupdownurl":[]}}}"""
        }
    }

    private companion object {
        const val ID = "117613"
        val HD_HASH = "c9".repeat(16)
        val SD_HASH = "9d".repeat(16)
        val SEARCH_HASH = "b2".repeat(16)
        const val HD_SIZE = 84_999_924L
        const val SD_SIZE = 25_324_955L
        val VIDEO = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, ID)
        val AUTHORITY = LiteVideoRealPlaybackAuthority(
            LiteVideoDeviceContext(
                LiteVideoBackend.LITE,
                LiteVideoContextKind.REGISTERED_LITE_529,
                LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                "1234567890123456",
                "fixture-dfid-registered",
            ),
            "fixture-namespace",
            1,
            "fixture-install",
            1,
        )
    }
}
