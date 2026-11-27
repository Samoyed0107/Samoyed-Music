package com.wenking.samoyedmusic.feature.video.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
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
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

class LiteVideoDownloadSecondRenditionTest {
    @Test
    fun delayedSuccessfulCompletionCannotOverwriteNewerResolutionOwner() {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val rendition = runBlocking {
            (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.label == "超清" }.rendition
        }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val details = AtomicInteger()
        wire.onDetail = {
            if (details.incrementAndGet() == 1) {
                started.countDown()
                check(release.await(20, TimeUnit.SECONDS))
            }
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val old = pool.submit<VideoSourceResolutionResult> { runBlocking { repository.resolve(rendition) } }
            assertTrue(started.await(20, TimeUnit.SECONDS))
            val fresh = runBlocking { repository.resolve(rendition) }
            assertTrue(fresh is VideoSourceResolutionResult.Success)
            // Inspect the exact slot owner, not the authority value: both attempts use B.
            val slotMapField = repository.javaClass.getDeclaredField("resolvedAuthorities")
            slotMapField.isAccessible = true
            val slots = slotMapField.get(repository) as Map<*, *>
            val resourceKey = rendition.copy(width = null, height = null, bitrate = null)
            val slot = requireNotNull(slots[resourceKey])
            val ownerField = slot.javaClass.getDeclaredField("attempt")
            ownerField.isAccessible = true
            val newerOwner = ownerField.get(slot)
            release.countDown()
            assertTrue(old.get(20, TimeUnit.SECONDS) is VideoSourceResolutionResult.Success)
            val after = requireNotNull(slots[resourceKey])
            assertSame(newerOwner, ownerField.get(after))
            assertTrue(repository.isCurrentSourceAuthority(rendition))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun differentRenditionsRemainIndependentDuringConcurrentResolution() {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val options = runBlocking {
            (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        }
        val renditions = options.filter { it.label == "标清" || it.label == "超清" }
            .map { it.rendition }
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        wire.onDetail = {
            entered.countDown()
            check(release.await(20, TimeUnit.SECONDS))
        }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = renditions.map { rendition ->
                pool.submit<VideoSourceResolutionResult> { runBlocking { repository.resolve(rendition) } }
            }
            assertTrue("Different renditions must enter Detail concurrently", entered.await(20, TimeUnit.SECONDS))
            release.countDown()
            assertTrue(futures.all { it.get(20, TimeUnit.SECONDS) is VideoSourceResolutionResult.Success })
            assertTrue(renditions.all { repository.isCurrentSourceAuthority(it) })
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun oldAuthorityFailureMustNotDeleteNewAuthoritySuccess() {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val rendition = runBlocking {
            (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.label == "超清" }.rendition
        }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val details = AtomicInteger()
        wire.onDetail = {
            if (details.incrementAndGet() == 1) {
                started.countDown()
                check(release.await(20, TimeUnit.SECONDS))
            }
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val old = pool.submit<VideoSourceResolutionResult> { runBlocking { repository.resolve(rendition) } }
            assertTrue(started.await(20, TimeUnit.SECONDS))
            wire.authority = AUTHORITY.copy(namespace = "new-authority", namespaceEpoch = 2)
            val newSource = runBlocking {
                (repository.resolve(rendition) as VideoSourceResolutionResult.Success).source
            }
            val runtime = VideoDownloadTransferRuntime(repository, VideoDownloadTransferEngine())
            val descriptor = runBlocking {
                (runtime.resolveDescriptor(rendition) as VideoDownloadResolvedDescriptorResult.Success).source
            }
            assertTrue(descriptor.isCurrentAuthority())
            release.countDown()
            assertEquals(
                VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired),
                (old.get(20, TimeUnit.SECONDS) as VideoSourceResolutionResult.Failure).reason,
            )
            assertTrue(newSource.isCurrentAuthority())
            assertTrue(repository.isCurrentSourceAuthority(rendition))
            assertTrue(descriptor.isCurrentAuthority())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun sameAuthorityOldNetworkFailureMustNotDeleteNewSuccess() {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val rendition = runBlocking {
            (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.label == "超清" }.rendition
        }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val details = AtomicInteger()
        wire.onDetail = {
            if (details.incrementAndGet() == 1) {
                started.countDown()
                check(release.await(20, TimeUnit.SECONDS))
                throw UnknownHostException("old request fails after successful B")
            }
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val old = pool.submit<VideoSourceResolutionResult> { runBlocking { repository.resolve(rendition) } }
            assertTrue(started.await(20, TimeUnit.SECONDS))
            val newSource = runBlocking {
                (repository.resolve(rendition) as VideoSourceResolutionResult.Success).source
            }
            val runtime = VideoDownloadTransferRuntime(repository, VideoDownloadTransferEngine())
            val descriptor = runBlocking {
                (runtime.resolveDescriptor(rendition) as VideoDownloadResolvedDescriptorResult.Success).source
            }
            assertTrue(descriptor.isCurrentAuthority())
            release.countDown()
            assertEquals(
                VideoSourceResolutionFailure.Transport(RemoteDataError.Network),
                (old.get(20, TimeUnit.SECONDS) as VideoSourceResolutionResult.Failure).reason,
            )
            assertTrue(newSource.isCurrentAuthority())
            assertTrue(repository.isCurrentSourceAuthority(rendition))
            assertTrue(descriptor.isCurrentAuthority())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun latestExplicitAuthenticationDenialInvalidatesEarlierCachedDescriptor() = runBlocking {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val rendition = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "超清" }.rendition
        val runtime = VideoDownloadTransferRuntime(repository, VideoDownloadTransferEngine())
        val descriptor = (runtime.resolveDescriptor(rendition) as VideoDownloadResolvedDescriptorResult.Success).source
        assertTrue(descriptor.isCurrentAuthority())
        wire.detailStatus = 401
        assertEquals(
            VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired),
            (repository.resolve(rendition) as VideoSourceResolutionResult.Failure).reason,
        )
        assertFalse("Confirmed newest 401 must fence an older cached mapping", repository.isCurrentSourceAuthority(rendition))
        assertFalse(descriptor.isCurrentAuthority())
    }

    @Test
    fun allFourRealRolesHaveIndependentDownloadPrivilegeAndExactIdentity() = runBlocking {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertEquals(listOf("标清", "高清", "超清", "蓝光"), options.map { it.label })
        assertTrue(options.all { it.enabled })
        assertEquals(listOf(SD_HASH, QHD_HASH, HD_HASH, FHD_HASH), wire.privilegeHashes)
        assertTrue(wire.behaviors.all { it == "download" })
        assertRendition(options[1].rendition, "qhd", QHD_HASH, 960, 540, QHD_SIZE)
        assertRendition(options[3].rendition, "fhd", FHD_HASH, 1920, 1080, FHD_SIZE)
        for (option in options) {
            assertTrue(repository.resolve(option.rendition) is VideoSourceResolutionResult.Success)
            assertEquals(option.rendition.providerHash, wire.sourceHashes.last())
        }
    }

    @Test
    fun qhdAndFhdDenialAndSourceIdentityMismatchFailClosed() = runBlocking {
        for ((hash, label) in listOf(QHD_HASH to "高清", FHD_HASH to "蓝光")) {
            val denied = Wire().apply { includeExtraTiers = true; deniedHashes += hash }
            val choices = (denied.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            assertFalse(choices.single { it.label == label }.enabled)
            assertEquals(3, choices.count { it.enabled })
            val allowed = Wire().apply { includeExtraTiers = true }
            val repository = allowed.repository()
            val exact = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.label == label }.rendition
            assertTrue(repository.authorize(exact.copy(providerHash = SD_HASH)) is RemoteDataResult.Failure)
            assertTrue(repository.authorize(exact.copy(videoRef = VIDEO.copy(nativeId = "998877"))) is RemoteDataResult.Failure)
            assertTrue(repository.authorize(exact.copy(filesize = exact.filesize!! + 1)) is RemoteDataResult.Failure)
            allowed.sourceSizeOverrides[hash] = exact.filesize!! + 1
            assertTrue(repository.resolve(exact) is VideoSourceResolutionResult.Failure)
        }
    }

    @Test
    fun roleLocalFailureAndAuthorityReplacementDoNotLeakEarlierChoices() = runBlocking {
        for (hash in listOf(QHD_HASH, FHD_HASH)) {
            val failed = Wire().apply { includeExtraTiers = true; failingPrivilegeHashes += hash }
            val options = (failed.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            assertEquals(3, options.count { it.enabled })
            assertEquals("下载授权状态暂未验证", options.single { it.rendition.providerHash == hash }.disabledReason)
            val replaced = Wire().apply { includeExtraTiers = true; invalidatingHashes += hash }
            assertTrue(replaced.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)
        }
    }

    @Test
    fun eachExtraRoleCanBeAbsentWithoutInventingAnotherRendition() = runBlocking {
        for (absent in listOf("qhd", "fhd")) {
            val wire = Wire().apply {
                includeExtraTiers = true
                if (absent == "qhd") includeQhd = false else includeFhd = false
            }
            val options = (wire.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            val missing = options.single { it.label == if (absent == "qhd") "高清" else "蓝光" }
            assertFalse(missing.enabled)
            assertEquals("该视频不提供此清晰度", missing.disabledReason)
            assertEquals(null, missing.rendition.filesize)
            assertEquals(3, options.count { it.enabled })
            assertFalse((if (absent == "qhd") QHD_HASH else FHD_HASH) in wire.privilegeHashes)
        }
    }

    @Test
    fun sameNativeMvIdProjectsExactIndependentSdAndHdRenditions() = runBlocking {
        val wire = Wire()
        val repository = wire.repository()

        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value

        assertEquals(listOf("标清", "高清", "超清", "蓝光"), options.map { it.label })
        val hd = options.single { it.label == "超清" }
        val sd = options.single { it.label == "标清" }
        assertTrue(hd.enabled)
        assertTrue(sd.enabled)
        assertFalse(options.single { it.label == "高清" }.enabled)
        assertFalse(options.single { it.label == "蓝光" }.enabled)

        assertRendition(hd.rendition, "hd", HD_HASH, 1280, 720, HD_SIZE)
        assertRendition(sd.rendition, "sd", SD_HASH, 768, 432, SD_SIZE)
        assertEquals(listOf(SD_HASH, HD_HASH), wire.privilegeHashes)
        assertTrue(wire.behaviors.all { it == "download" })
    }

    @Test
    fun privilegeAdmissionIsIndependentInBothDirections() = runBlocking {
        for ((denied, enabledLabel, disabledLabel) in listOf(
            Triple(HD_HASH, "标清", "超清"),
            Triple(SD_HASH, "超清", "标清"),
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
        val sd = options.single { it.label == "标清" }.rendition

        val mutations = listOf(
            sd.copy(providerHash = HD_HASH),
            sd.copy(providerTier = "hd"),
            sd.copy(filesize = SD_SIZE + 1),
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
        val sd = owner.state.options.single { it.label == "标清" }
        owner.selectRendition(sd).join()
        val attempt = repository.loadState().activeAttemptsById.values.single()
        assertEquals(listOf(attempt.operationId), runtime.scheduled)
        val restored = AtomicFileVideoDownloadRepository(disk).getAttemptByOperationId(attempt.operationId)!!
        assertEquals(sd.rendition, restored.identity.toVideoRendition())
        assertFalse(disk.read()!!.contains("https://"))
        assertEquals(listOf(SD_HASH, HD_HASH, SD_HASH), wire.privilegeHashes)
        assertTrue(wire.sourceHashes.isEmpty())
    }

    @Test
    fun sdFreshDetailAndAuthorityChangesCannotReachOrAdmitSource() = runBlocking {
        for (stage in listOf("detail", "privilege", "source", "missing")) {
            val wire = Wire()
            val repository = wire.repository()
            val sd = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
                .single { it.label == "标清" }.rendition
            when (stage) {
                "detail" -> wire.transformDetail = { it.replace(SD_HASH, "7e".repeat(16)) }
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
        val sd = owner.state.options.single { it.label == "标清" }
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
            .single { it.label == "标清" }.rendition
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
            assertEquals(listOf(SD_HASH, HD_HASH, SD_HASH, SD_HASH), wire.privilegeHashes)
            assertEquals(1, opened)
            assertFalse(disk.read()!!.contains("https://"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun zeroAndMalformedSizeNeverEnableDownloadButMissingSizeAndDimensionsDo() = runBlocking {
        for (replacement in listOf(",\"sd_filesize\":\"0\"", ",\"sd_filesize\":\"bad\"")) {
            val wire = Wire().apply {
                transformDetail = { it.replace(",\"sd_filesize\":\"$SD_SIZE\"", replacement) }
            }
            when (val result = wire.repository().loadOptions(VIDEO, SEARCH_HASH)) {
                is RemoteDataResult.Success -> assertFalse(result.value.single { it.label == "标清" }.enabled)
                is RemoteDataResult.Failure -> Unit
            }
            assertFalse(wire.privilegeHashes.contains(SD_HASH))
        }
        val missingSize = Wire().apply {
            transformDetail = { it.replace(",\"sd_filesize\":\"$SD_SIZE\"", "") }
        }
        val missingSizeOptions = (missingSize.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertTrue(missingSizeOptions.single { it.label == "标清" }.enabled)
        assertTrue(missingSize.privilegeHashes.contains(SD_HASH))

        val missingDimension = Wire().apply {
            transformDetail = { it.replace(",\"sd_height\":432", "") }
        }
        val options = (missingDimension.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertTrue(options.single { it.label == "标清" }.enabled)
        assertTrue(missingDimension.privilegeHashes.contains(SD_HASH))
    }

    @Test
    fun resolveUsesExactRoleSpecificSourceAndFreshPrivilege() = runBlocking {
        val wire = Wire()
        val repository = wire.repository()
        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        val hd = options.single { it.label == "超清" }.rendition
        val sd = options.single { it.label == "标清" }.rendition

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
        assertTrue(absentOptions.single { it.label == "标清" }.disabledReason!!.contains("不提供"))

        val failed = Wire().apply { failingPrivilegeHashes += SD_HASH }
        val failedOptions = (failed.repository().loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertTrue(failedOptions.single { it.label == "超清" }.enabled)
        assertTrue(failedOptions.single { it.label == "标清" }.disabledReason!!.contains("暂未验证"))

        val stale = Wire().apply { stalePrivilegeHashes += SD_HASH }
        assertTrue(stale.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)

        val wrongSize = Wire()
        val wrongSizeRepository = wrongSize.repository()
        val sd = ((wrongSizeRepository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "标清" }.rendition)
        wrongSize.sourceSizeOverrides[SD_HASH] = SD_SIZE + 1
        assertTrue(wrongSizeRepository.resolve(sd) is VideoSourceResolutionResult.Failure)

        val opaquePath = Wire()
        val opaquePathRepository = opaquePath.repository()
        val opaquePathSd = ((opaquePathRepository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "标清" }.rendition)
        opaquePath.sourceSuffixOverrides[SD_HASH] = ".m3u8"
        assertTrue(opaquePathRepository.resolve(opaquePathSd) is VideoSourceResolutionResult.Success)
    }

    @Test
    fun sharedAuthorityInvalidatedDuringEitherPrivilegeRejectsEntireBatch() = runBlocking {
        for (hash in listOf(SD_HASH, HD_HASH)) {
            for (unregister in listOf(false, true)) {
                val wire = Wire().apply {
                    invalidatingHashes += hash
                    unregisterOnInvalidation = unregister
                }
                assertTrue(wire.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)
                assertEquals(if (hash == SD_HASH) listOf(SD_HASH) else listOf(SD_HASH, HD_HASH), wire.privilegeHashes)
            }
        }
    }

    @Test
    fun finalBatchAuthorityCheckRejectsExpiredPrivileges() = runBlocking {
        val wire = Wire().apply { invalidateAtFinalBatchCheck = true }
        assertTrue(wire.repository().loadOptions(VIDEO, SEARCH_HASH) is RemoteDataResult.Failure)
        assertEquals(listOf(SD_HASH, HD_HASH), wire.privilegeHashes)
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

    @Test
    fun allFourResolvedSourcesAndDescriptorsExpireWhenAuthorityIsRemoved() = runBlocking {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val options = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
        assertEquals(listOf("sd", "qhd", "hd", "fhd"), options.map { it.rendition.providerTier })

        var standardCalls = 0
        val standard = object : VideoSourceRepository {
            override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
                standardCalls++
                error("Standard branch must not resolve a Lite rendition")
            }

            override fun isCurrentSourceAuthority(rendition: VideoRendition): Boolean {
                standardCalls++
                return false
            }
        }
        val combined = backendVideoDownloadSourceRepository(standard, repository)
        val runtime = VideoDownloadTransferRuntime(combined, VideoDownloadTransferEngine())
        val resolved = options.map { option ->
            val source = (combined.resolve(option.rendition) as VideoSourceResolutionResult.Success).source
            val descriptor = (runtime.resolveDescriptor(option.rendition) as VideoDownloadResolvedDescriptorResult.Success).source
            assertTrue(source.isCurrentAuthority())
            assertTrue(repository.isCurrentSourceAuthority(option.rendition))
            assertTrue(combined.isCurrentSourceAuthority(option.rendition))
            assertTrue(descriptor.isCurrentAuthority())
            Triple(option.rendition, source, descriptor)
        }

        wire.authority = null

        for ((rendition, source, descriptor) in resolved) {
            assertFalse(source.isCurrentAuthority())
            assertFalse(repository.isCurrentSourceAuthority(rendition))
            assertFalse(combined.isCurrentSourceAuthority(rendition))
            assertFalse(descriptor.isCurrentAuthority())
            val fresh = repository.resolve(rendition) as VideoSourceResolutionResult.Failure
            assertEquals(
                VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired),
                fresh.reason,
            )
        }
        assertEquals(0, standardCalls)
    }

    @Test
    fun replacementAuthorityCannotReviveOldSourceAndFreshAuthorityExpiresIndependently() = runBlocking {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val rendition = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "超清" }.rendition
        val runtime = VideoDownloadTransferRuntime(repository, VideoDownloadTransferEngine())

        val sourceA = (repository.resolve(rendition) as VideoSourceResolutionResult.Success).source
        val descriptorA = (runtime.resolveDescriptor(rendition) as VideoDownloadResolvedDescriptorResult.Success).source
        assertTrue(sourceA.isCurrentAuthority())
        assertTrue(descriptorA.isCurrentAuthority())

        val authorityB = AUTHORITY.copy(
            namespace = "fixture-namespace-b",
            namespaceEpoch = AUTHORITY.namespaceEpoch + 1,
            credentialEpoch = AUTHORITY.credentialEpoch + 1,
        )
        wire.authority = authorityB

        assertFalse(sourceA.isCurrentAuthority())
        assertFalse(descriptorA.isCurrentAuthority())
        assertFalse(repository.isCurrentSourceAuthority(rendition))

        val sourceCallsBeforeB = wire.sourceHashes.size
        val privilegeCallsBeforeB = wire.privilegeHashes.size
        val sourceB = (repository.resolve(rendition) as VideoSourceResolutionResult.Success).source
        val descriptorB = (runtime.resolveDescriptor(rendition) as VideoDownloadResolvedDescriptorResult.Success).source
        assertTrue(sourceB.isCurrentAuthority())
        assertTrue(descriptorB.isCurrentAuthority())
        assertTrue(repository.isCurrentSourceAuthority(rendition))
        assertTrue(wire.sourceHashes.size > sourceCallsBeforeB)
        assertTrue(wire.privilegeHashes.size > privilegeCallsBeforeB)
        assertFalse(sourceA.isCurrentAuthority())
        assertFalse(descriptorA.isCurrentAuthority())

        wire.authority = null

        assertFalse(sourceB.isCurrentAuthority())
        assertFalse(descriptorB.isCurrentAuthority())
        assertFalse(repository.isCurrentSourceAuthority(rendition))
    }

    @Test
    fun repositoryCurrentnessFailsClosedForWrongBackendMalformedIdentityAndMissingRegistration() = runBlocking {
        val wire = Wire().apply { includeExtraTiers = true }
        val repository = wire.repository()
        val valid = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value
            .single { it.label == "超清" }.rendition

        assertFalse(repository.isCurrentSourceAuthority(valid))
        assertTrue(repository.resolve(valid) is VideoSourceResolutionResult.Success)
        assertTrue(repository.isCurrentSourceAuthority(valid))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(backend = KugouBackend.STANDARD)))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(providerTier = "sq")))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(providerHash = "bad")))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(liteSearchMvHash = null)))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "998877"),
        )))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(providerHash = "7e".repeat(16))))
        assertFalse(repository.isCurrentSourceAuthority(valid.copy(
            providerTier = "qhd",
            providerHash = QHD_HASH,
            width = 960,
            height = 540,
            filesize = QHD_SIZE,
        )))
        wire.authority = null
        assertFalse(repository.isCurrentSourceAuthority(valid))
    }

    @Test
    fun dimensionsAndBitrateCanChangeWithoutReplacingSelectedResource() = runBlocking {
        val wire = Wire()
        val repository = wire.repository()
        val selected = (repository.loadOptions(VIDEO, SEARCH_HASH) as RemoteDataResult.Success).value.single { it.label == "标清" }.rendition
        wire.sdWidth = 800
        wire.transformDetail = { it.replace(",\"sd_height\":432", "").replace("\"sd_bitrate\":700000", "\"sd_bitrate\":900000") }
        assertTrue(repository.authorize(selected) is RemoteDataResult.Success)
        assertTrue(repository.resolve(selected) is VideoSourceResolutionResult.Success)
        assertTrue(repository.isCurrentSourceAuthority(selected))
        val withoutDisplayMetadata = selected.copy(width = null, height = null, bitrate = null)
        assertTrue(repository.isCurrentSourceAuthority(withoutDisplayMetadata))
        assertTrue(repository.authorize(withoutDisplayMetadata) is RemoteDataResult.Success)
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
        @Volatile var onDetail: (() -> Unit)? = null
        @Volatile var detailStatus: Int = 200
        @Volatile
        var authority: LiteVideoRealPlaybackAuthority? = AUTHORITY
        var includeSd = true
        var includeExtraTiers = false
        var includeQhd = true
        var includeFhd = true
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
                    "/v1/video" -> {
                        onDetail?.invoke()
                        transformDetail(detailBody())
                    }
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
                LiteVideoProviderHttpResponse(if (request.url.encodedPath == "/v1/video") detailStatus else 200, body)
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
            val qhd = if (includeExtraTiers && includeQhd) {
                ""","qhd_hash":"$QHD_HASH","qhd_width":960,"qhd_height":540,"qhd_bitrate":1000000,"qhd_filesize":"$QHD_SIZE""""
            } else ""
            val fhd = if (includeExtraTiers && includeFhd) {
                ""","fhd_hash":"$FHD_HASH","fhd_width":1920,"fhd_height":1080,"fhd_bitrate":2500000,"fhd_filesize":"$FHD_SIZE""""
            } else ""
            return """{"status":1,"error_code":0,"data":[{"video_id":"$ID","hd_hash":"$HD_HASH","hd_width":1280,"hd_height":720,"hd_bitrate":1400000,"hd_filesize":"$HD_SIZE"$sd$qhd$fhd,"mkv_sd_hash":"$SEARCH_HASH"}]}"""
        }

        private fun privilegeBody(hash: String): String {
            val denied = hash in deniedHashes
            val size = when (hash) {
                HD_HASH -> HD_SIZE
                SD_HASH -> sdSize
                QHD_HASH -> QHD_SIZE
                FHD_HASH -> FHD_SIZE
                else -> error("Unexpected privilege hash $hash")
            }
            return """{"status":1,"error_code":0,"data":[{"id":$ID,"hash":"$hash","status":1,"privilege":${if (denied) 4 else 0},"level":0,"pay_type":0,"sale_mode":0,"fail_process":0,"cid":0,"prices":{"rgl":0},"relate_goods":[],"info":{"filesize":$size}}]}"""
        }

        private fun sourceBody(hash: String): String {
            val expected = when (hash) {
                HD_HASH -> HD_SIZE
                SD_HASH -> sdSize
                QHD_HASH -> QHD_SIZE
                FHD_HASH -> FHD_SIZE
                else -> error("Unexpected source hash $hash")
            }
            val size = sourceSizeOverrides[hash] ?: expected
            val suffix = sourceSuffixOverrides[hash] ?: ".mp4"
            val key = hash.lowercase()
            return """{"status":1,"privileges":{"$key":0},"data":{"$key":{"filesize":"$size","downurl":"https://fsmvpc.kugou.com/$key$suffix","backupdownurl":[]}}}"""
        }
    }

    private companion object {
        const val ID = "117613"
        val HD_HASH = "c9".repeat(16)
        val QHD_HASH = "a3".repeat(16)
        val FHD_HASH = "f4".repeat(16)
        val SD_HASH = "9d".repeat(16)
        val SEARCH_HASH = "b2".repeat(16)
        const val HD_SIZE = 84_999_924L
        const val QHD_SIZE = 45_206_950L
        const val FHD_SIZE = 163_993_391L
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
