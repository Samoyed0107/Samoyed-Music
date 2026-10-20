package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvClaim
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadTransferRuntime
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadTransferEngine
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadResolvedDescriptorResult
import com.wenking.samoyedmusic.feature.video.download.backendVideoDownloadSourceRepository
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardMvProductContractTest {
    @Test
    fun playbackProjectionRetainsConflictingRoleAsUnknownRatherThanAbsent() {
        val projected = requireNotNull(projectStandardMvPlaybackRenditions(VIDEO_REF, listOf(
            rendition(StandardMvProductRole.SD, "a".repeat(32)),
            rendition(StandardMvProductRole.HD, "b".repeat(32)),
            rendition(StandardMvProductRole.HD, "c".repeat(32)),
        )))
        assertEquals(StandardMvRoleResolution.Invalid(StandardMvProductRole.HD),
            resolveStandardMvRole(VIDEO_REF, StandardMvProductRole.HD, projected))
    }

    @Test
    fun oldDescriptorCannotBeReauthorizedByNewerSessionResolution() = runBlocking {
        val gateway = FakePrivilegeGateway(StandardMvDecision.GRANTED)
        var opens = 0
        val requested = rendition(StandardMvProductRole.SD, "a".repeat(32)).copy(filesize = 8L)
        val authorized = StandardMvAuthorizedSourceRepository(gateway, StandardMvBehavior.DOWNLOAD,
            VideoSourceRepository {
                VideoSourceResolutionResult.Success(ResolvedVideoSource(it.videoRef, it,
                    "https://example.invalid/one.mp4", emptyList(), 8L, "mp4"))
            })
        val transfer = VideoDownloadTransferRuntime(authorized, VideoDownloadTransferEngine(ByteRangeTransferTransport { _, _ ->
            opens++
            ByteRangeTransferResponse(200, ByteArrayInputStream("abcdefgh".toByteArray()), 8L, null)
        }))
        val oldDescriptor = (transfer.resolveDescriptor(requested) as VideoDownloadResolvedDescriptorResult.Success).source
        gateway.generation++
        assertTrue(transfer.resolveDescriptor(requested) is VideoDownloadResolvedDescriptorResult.Success)
        val file = Files.createTempDirectory("r17-old-generation").resolve("partial.mp4").toFile()
        try {
            transfer.transferResolved(oldDescriptor, file)
            assertEquals(0, opens)
        } finally { file.delete(); file.parentFile.delete() }
    }

    @Test
    fun expiredAuthorityCannotOpenCdnAfterDescriptorResolution() = runBlocking {
        val gateway = FakePrivilegeGateway(StandardMvDecision.GRANTED)
        var opens = 0
        val requested = rendition(StandardMvProductRole.SD, "a".repeat(32)).copy(filesize = 8L)
        val authorized = StandardMvAuthorizedSourceRepository(gateway, StandardMvBehavior.DOWNLOAD,
            VideoSourceRepository {
                VideoSourceResolutionResult.Success(ResolvedVideoSource(it.videoRef, it,
                    "https://example.invalid/one.mp4", emptyList(), 8L, "mp4"))
            })
        val transfer = VideoDownloadTransferRuntime(
            backendVideoDownloadSourceRepository(authorized, VideoSourceRepository { error("Lite must not run") }),
            VideoDownloadTransferEngine(object : ByteRangeTransferTransport {
                override fun open(url: String, startByte: Long): ByteRangeTransferResponse {
                    opens++
                    return ByteRangeTransferResponse(200, ByteArrayInputStream("abcdefgh".toByteArray()), 8L, null)
                }
            }),
        )
        val descriptor = (transfer.resolveDescriptor(requested) as VideoDownloadResolvedDescriptorResult.Success).source
        gateway.current = false
        val file = Files.createTempDirectory("r17-expired-source").resolve("partial.mp4").toFile()
        try {
            transfer.transferResolved(descriptor, file)
            assertEquals(0, opens)
        } finally { file.delete(); file.parentFile.delete() }
    }

    @Test
    fun expiredAuthorityCannotOpenBackupCandidate() = runBlocking {
        val gateway = FakePrivilegeGateway(StandardMvDecision.GRANTED)
        var opens = 0
        val requested = rendition(StandardMvProductRole.SD, "a".repeat(32)).copy(filesize = 8L)
        val authorized = StandardMvAuthorizedSourceRepository(gateway, StandardMvBehavior.DOWNLOAD,
            VideoSourceRepository {
                VideoSourceResolutionResult.Success(ResolvedVideoSource(it.videoRef, it,
                    "https://example.invalid/one.mp4", listOf("https://example.invalid/two.mp4"), 8L, "mp4"))
            })
        val transfer = VideoDownloadTransferRuntime(authorized, VideoDownloadTransferEngine(object : ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long): ByteRangeTransferResponse {
                opens++
                gateway.current = false
                throw IOException("synthetic primary failure and session replacement")
            }
        }))
        val file = Files.createTempDirectory("r17-expired-backup").resolve("partial.mp4").toFile()
        try {
            transfer.execute(requested, file)
            assertEquals(1, opens)
        } finally { file.delete(); file.parentFile.delete() }
    }

    @Test
    fun returnedSourceCannotSubstituteRoleBackendOrCodecWithTheSameHash() = runBlocking {
        val requested = rendition(StandardMvProductRole.SD, "a".repeat(32))
        for (wrong in listOf(
            requested.copy(providerTier = "fhd"),
            requested.copy(backend = KugouBackend.LITE),
            requested.copy(codecFamily = "HEVC_H265"),
        )) {
            val repository = StandardMvAuthorizedSourceRepository(
                FakePrivilegeGateway(StandardMvDecision.GRANTED), StandardMvBehavior.PLAY,
                VideoSourceRepository {
                    VideoSourceResolutionResult.Success(ResolvedVideoSource(
                        wrong.videoRef, wrong, "https://example.invalid/wrong.mp4", emptyList(), 123L, "mp4",
                    ))
                },
            )
            assertTrue(repository.resolve(requested) is VideoSourceResolutionResult.Failure)
        }
    }

    @Test
    fun fourProductRowsBindExactStandardNativeRoles() {
        assertEquals(
            listOf("标清", "高清", "超清", "蓝光"),
            StandardMvProductRole.entries.map { it.productLabel },
        )
        assertEquals(listOf("SD", "HD", "SQ", "RQ"), StandardMvProductRole.entries.map { it.nativeRole })
        assertEquals(listOf(2, 3, 4, 5), StandardMvProductRole.entries.map { it.level })
        assertEquals(listOf("sd", "qhd", "hd", "fhd"), StandardMvProductRole.entries.map { it.providerTier })

        StandardMvProductRole.entries.forEachIndexed { index, role ->
            val resolved = resolveStandardMvRole(
                VIDEO_REF,
                role,
                listOf(rendition(role, "${index + 1}".repeat(32))),
            )
            assertTrue(resolved is StandardMvRoleResolution.Present)
            val present = resolved as StandardMvRoleResolution.Present
            assertEquals(role, present.role)
            assertEquals(role.providerTier, present.rendition.providerTier)
            assertEquals("${index + 1}".repeat(32), present.rendition.providerHash)
        }
    }

    @Test
    fun playbackProjectionKeepsNativeFourTierOrderAndProductLabels() {
        val projected = requireNotNull(
            projectStandardMvPlaybackRenditions(
                VIDEO_REF,
                listOf(
                    rendition(StandardMvProductRole.RQ, "4".repeat(32)),
                    rendition(StandardMvProductRole.SD, "1".repeat(32)),
                    rendition(StandardMvProductRole.SQ, "3".repeat(32)),
                    rendition(StandardMvProductRole.HD, "2".repeat(32)),
                ),
            ),
        )

        assertEquals(
            listOf(
                StandardMvProductRole.SD,
                StandardMvProductRole.HD,
                StandardMvProductRole.SQ,
                StandardMvProductRole.RQ,
            ),
            projected.mapNotNull(::standardMvRoleFor),
        )
        assertEquals(
            listOf("标清", "高清", "超清", "蓝光"),
            projected.map(::remoteVideoRenditionLabel),
        )
    }

    @Test
    fun absentAndConflictingRoleEvidenceFailClosed() {
        val absent = resolveStandardMvRole(VIDEO_REF, StandardMvProductRole.RQ, emptyList())
        assertEquals(StandardMvRoleResolution.Absent(StandardMvProductRole.RQ), absent)

        val conflicting = resolveStandardMvRole(
            VIDEO_REF,
            StandardMvProductRole.HD,
            listOf(
                rendition(StandardMvProductRole.HD, "a".repeat(32)),
                rendition(StandardMvProductRole.HD, "b".repeat(32)),
            ),
        )
        assertEquals(StandardMvRoleResolution.Invalid(StandardMvProductRole.HD), conflicting)

        val placeholder = standardMvDisabledPlaceholder(VIDEO_REF, StandardMvProductRole.RQ)
        assertEquals(KugouBackend.STANDARD, placeholder.backend)
        assertEquals("fhd", placeholder.providerTier)
        assertEquals(null, placeholder.providerHash)
    }

    @Test
    fun authorizedSourceRequiresExactBehaviorRoleAndCurrentGeneration() = runBlocking {
        val rendition = rendition(StandardMvProductRole.HD, "a".repeat(32))
        val privileges = FakePrivilegeGateway(StandardMvDecision.GRANTED)
        var delegateCalls = 0
        val delegate = VideoSourceRepository { requested ->
            delegateCalls += 1
            VideoSourceResolutionResult.Success(
                ResolvedVideoSource(
                    videoRef = requested.videoRef,
                    rendition = requested,
                    primaryUrl = "https://example.invalid/video",
                    backupUrls = emptyList(),
                    expectedFileSize = 123L,
                    containerFamily = "mp4",
                ),
            )
        }
        val repository = StandardMvAuthorizedSourceRepository(
            privileges = privileges,
            behavior = StandardMvBehavior.DOWNLOAD,
            delegate = delegate,
        )

        val result = repository.resolve(rendition)

        assertTrue(result is VideoSourceResolutionResult.Success)
        assertEquals(1, delegateCalls)
        assertEquals(1, privileges.claims.size)
        with(privileges.claims.single()) {
            assertEquals(VIDEO_REF.nativeId, videoId)
            assertEquals(3, level)
            assertEquals("a".repeat(32), hash)
            assertEquals(StandardMvBehavior.DOWNLOAD, behavior)
        }
        assertEquals(2, privileges.currentChecks)
    }

    @Test
    fun playSourceAuthorizationUsesPlayBehaviorAndExactNativeRole() = runBlocking {
        val rendition = rendition(StandardMvProductRole.RQ, "d".repeat(32))
        val privileges = FakePrivilegeGateway(StandardMvDecision.GRANTED)
        val repository = StandardMvAuthorizedSourceRepository(
            privileges = privileges,
            behavior = StandardMvBehavior.PLAY,
            delegate = VideoSourceRepository { requested ->
                VideoSourceResolutionResult.Success(
                    ResolvedVideoSource(
                        videoRef = requested.videoRef,
                        rendition = requested,
                        primaryUrl = "https://example.invalid/play",
                        backupUrls = emptyList(),
                        expectedFileSize = 456L,
                        containerFamily = "mp4",
                    ),
                )
            },
        )

        val result = repository.resolve(rendition)

        assertTrue(result is VideoSourceResolutionResult.Success)
        with(privileges.claims.single()) {
            assertEquals(VIDEO_REF.nativeId, videoId)
            assertEquals(5, level)
            assertEquals("d".repeat(32), hash)
            assertEquals(StandardMvBehavior.PLAY, behavior)
        }
        assertEquals(2, privileges.currentChecks)
    }

    @Test
    fun deniedOrStaleAuthorityNeverReachesSourceDelegate() = runBlocking {
        val rendition = rendition(StandardMvProductRole.SQ, "b".repeat(32))
        var delegateCalls = 0
        val delegate = VideoSourceRepository {
            delegateCalls += 1
            error("delegate must not run")
        }

        val denied = StandardMvAuthorizedSourceRepository(
            FakePrivilegeGateway(StandardMvDecision.DENIED),
            StandardMvBehavior.PLAY,
            delegate,
        ).resolve(rendition)
        assertTrue(denied is VideoSourceResolutionResult.Failure)
        assertEquals(
            RemoteDataError.AccessDenied,
            ((denied as VideoSourceResolutionResult.Failure).reason as VideoSourceResolutionFailure.Transport).error,
        )

        val staleGateway = FakePrivilegeGateway(StandardMvDecision.GRANTED, current = false)
        val stale = StandardMvAuthorizedSourceRepository(
            staleGateway,
            StandardMvBehavior.DOWNLOAD,
            delegate,
        ).resolve(rendition)
        assertTrue(stale is VideoSourceResolutionResult.Failure)
        assertEquals(
            RemoteDataError.AuthRequired,
            ((stale as VideoSourceResolutionResult.Failure).reason as VideoSourceResolutionFailure.Transport).error,
        )
        assertEquals(0, delegateCalls)
    }

    @Test
    fun resolvedSourceMustRemainBoundToExactVideoAndHash() = runBlocking {
        val rendition = rendition(StandardMvProductRole.SD, "c".repeat(32))
        val privileges = FakePrivilegeGateway(StandardMvDecision.GRANTED)
        val mismatched = rendition.copy(providerHash = "d".repeat(32))
        val repository = StandardMvAuthorizedSourceRepository(
            privileges,
            StandardMvBehavior.DOWNLOAD,
            VideoSourceRepository {
                VideoSourceResolutionResult.Success(
                    ResolvedVideoSource(
                        videoRef = it.videoRef,
                        rendition = mismatched,
                        primaryUrl = "https://example.invalid/wrong",
                        backupUrls = emptyList(),
                        expectedFileSize = 321L,
                        containerFamily = "mp4",
                    ),
                )
            },
        )

        val result = repository.resolve(rendition)

        assertEquals(
            VideoSourceResolutionFailure.InvalidResponse,
            (result as VideoSourceResolutionResult.Failure).reason,
        )
        assertEquals(2, privileges.currentChecks)
    }

    private class FakePrivilegeGateway(
        private val decision: StandardMvDecision,
        var current: Boolean = true,
    ) : StandardMvPrivilegeGateway {
        val claims = mutableListOf<StandardMvClaim>()
        var currentChecks = 0
        var generation = 7L

        override suspend fun check(
            videoId: String,
            level: Int,
            hash: String,
            behavior: StandardMvBehavior,
        ): StandardMvPrivilegeResult {
            val claim = StandardMvClaim(videoId, level, hash, behavior, sessionGeneration = generation)
            claims += claim
            return StandardMvPrivilegeResult(decision, claim)
        }

        override fun isCurrent(result: StandardMvPrivilegeResult): Boolean {
            currentChecks += 1
            return current && result.claim.sessionGeneration == generation
        }
    }

    private fun rendition(
        role: StandardMvProductRole,
        hash: String,
    ) = VideoRendition(
        videoRef = VIDEO_REF,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = role.providerTier,
        width = when (role) {
            StandardMvProductRole.SD -> 640
            StandardMvProductRole.HD -> 960
            StandardMvProductRole.SQ -> 1280
            StandardMvProductRole.RQ -> 1920
        },
        height = when (role) {
            StandardMvProductRole.SD -> 360
            StandardMvProductRole.HD -> 540
            StandardMvProductRole.SQ -> 720
            StandardMvProductRole.RQ -> 1080
        },
        bitrate = 1_000_000L + role.level,
        filesize = 10_000_000L + role.level,
        providerHash = hash,
        containerFamily = "mp4",
        backend = KugouBackend.STANDARD,
    )

    private companion object {
        val VIDEO_REF = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "17737761",
        )
    }
}
