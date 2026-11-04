package com.wenking.samoyedmusic.feature.account.mvcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MvCollectReadRepositoryTest {
    @Test
    fun exactMvPresenceCanProveCollectedBeforeFullPagination() = runBlocking {
        val fixture = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":150,"info":[{"video_id":3520,"is_short":0,"provider":"A","video_name":"MV"}]}}""",
        )
        val state = repository(KugouBackend.STANDARD).readState(fixture.context, target())
        assertEquals(MvCollectState.Collected, state)
        assertEquals(1, fixture.requests.size)
    }

    @Test
    fun exactShortCollisionIsUnknown() = runBlocking {
        val fixture = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":1,"info":[{"video_id":3520,"is_short":1,"provider":"A","video_name":"Short"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(fixture.context, target()))
    }

    @Test
    fun positiveEvidenceCannotBypassTotalDuplicateMetadataOrSubtypeConflicts() = runBlocking {
        val contradictoryTotal = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":0,"info":[{"video_id":3520,"is_short":0,"provider":"A","video_name":"MV"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(contradictoryTotal.context, target()))

        val metadataConflict = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":2,"info":[{"video_id":3520,"is_short":0,"provider":"A","video_name":"A"},{"video_id":3520,"is_short":0,"provider":"A","video_name":"B"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(metadataConflict.context, target()))

        val subtypeConflict = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":2,"info":[{"video_id":3520,"is_short":0,"provider":"A","video_name":"MV"},{"video_id":3520,"is_short":1,"provider":"A","video_name":"Short"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(subtypeConflict.context, target()))

        val duplicateAcrossPages = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":3,"info":[{"video_id":1,"is_short":0,"provider":"A","video_name":"A"}]}}""",
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":3,"info":[{"video_id":1,"is_short":0,"provider":"A","video_name":"B"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD, 1).readState(duplicateAcrossPages.context, target()))
    }

    @Test
    fun completeEmptySnapshotProvesNotCollected() = runBlocking {
        val fixture = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":0,"info":[]}}""",
        )
        assertEquals(MvCollectState.NotCollected, repository(KugouBackend.STANDARD).readState(fixture.context, target()))
    }

    @Test
    fun stableCompletePaginationProvesAbsence() = runBlocking {
        val firstRows = (1..100).joinToString(",") {
            """{"video_id":$it,"is_short":0,"provider":"A","video_name":"M$it"}"""
        }
        val fixture = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":101,"info":[$firstRows]}}""",
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":101,"info":[{"video_id":101,"is_short":0,"provider":"A","video_name":"M101"}]}}""",
        )
        assertEquals(MvCollectState.NotCollected, repository(KugouBackend.STANDARD).readState(fixture.context, target()))
        assertEquals(2, fixture.requests.size)
        assertTrue(requireNotNull(fixture.requests[1].body).contains("\"page\":2"))
    }

    @Test
    fun versionDriftDuplicateUnresolvedOrIncompleteNeverProveAbsence() = runBlocking {
        val versionDrift = queue(
            KugouBackend.STANDARD,
            page(total = 2, ver = 7, id = 1),
            page(total = 2, ver = 8, id = 2),
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD, 1).readState(versionDrift.context, target()))

        val duplicate = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":2,"info":[{"video_id":1,"is_short":0,"provider":"A","video_name":"A"},{"video_id":1,"is_short":0,"provider":"A","video_name":"A"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(duplicate.context, target()))

        val unresolved = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":1,"info":[{"video_id":1,"provider":"A","video_name":"A"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(unresolved.context, target()))

        val incomplete = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":2,"info":[{"video_id":1,"is_short":0,"provider":"A","video_name":"A"}]}}""",
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":2,"info":[]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD, 1).readState(incomplete.context, target()))

        val oversized = queue(
            KugouBackend.STANDARD,
            """{"status":1,"error_code":0,"data":{"ver":7,"ctotal":2,"info":[{"video_id":1,"is_short":0,"provider":"A","video_name":"A"},{"video_id":2,"is_short":0,"provider":"A","video_name":"B"}]}}""",
        )
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD, 1).readState(oversized.context, target()))
    }

    @Test
    fun currentnessAndBackendNamespaceAreRequired() = runBlocking {
        var current = true
        val fixture = queue(
            KugouBackend.STANDARD,
            page(total = 2, ver = 7, id = 1),
            page(total = 2, ver = 7, id = 2),
            onExecute = { if (it == 1) current = false },
        )
        val repo = KugouMvCollectReadRepository(
            profile = MvCollectBackendProfile.Standard1005_20489,
            gate = openGate(MvCollectBackendProfile.Standard1005_20489),
            isContextCurrent = { current },
            pageSize = 1,
        )
        assertEquals(MvCollectState.Unknown, repo.readState(fixture.context, target()))
        assertEquals(1, fixture.requests.size)

        val liteContext = queue(KugouBackend.LITE, page(0, 7, null))
        assertEquals(MvCollectState.Unknown, repository(KugouBackend.STANDARD).readState(liteContext.context, target()))
    }

    private data class Fixture(
        val context: AuthenticatedRequestContext,
        val requests: MutableList<AuthenticatedRequest>,
    )

    private fun queue(
        backend: KugouBackend,
        vararg bodies: String,
        onExecute: (Int) -> Unit = {},
    ): Fixture {
        val responses = ArrayDeque(bodies.toList())
        val requests = mutableListOf<AuthenticatedRequest>()
        val executor = AuthenticatedRequestExecutor { request ->
            requests += request
            onExecute(requests.size)
            AuthenticatedResponse(200, responses.removeFirst())
        }
        val namespace = if (backend == KugouBackend.STANDARD) KugouSessionNamespace.STANDARD else KugouSessionNamespace.LITE
        return Fixture(
            AuthenticatedRequestContext(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
                sessionGeneration = SessionGeneration(1, namespace),
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
                executor = executor,
                sessionNamespace = namespace,
            ),
            requests,
        )
    }

    private fun repository(backend: KugouBackend, pageSize: Int = 100) =
        KugouMvCollectReadRepository(
            profile = if (backend == KugouBackend.STANDARD) {
                MvCollectBackendProfile.Standard1005_20489
            } else {
                MvCollectBackendProfile.Lite3116_11440
            },
            gate = openGate(
                if (backend == KugouBackend.STANDARD) {
                    MvCollectBackendProfile.Standard1005_20489
                } else {
                    MvCollectBackendProfile.Lite3116_11440
                },
            ),
            isContextCurrent = { true },
            pageSize = pageSize,
        )

    private fun openGate(profile: MvCollectBackendProfile) =
        MvCollectProviderGate(readAccepted = setOf(profile))

    private suspend fun target(): MvCollectIdentity {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "3520")
        val song = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "7")
        val repository = VideoRelationRepository {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(song to listOf(SongVideoRelation(song, ref))),
                    renditionsByVideo = emptyMap(),
                ),
            )
        }
        return requireNotNull(MvCollectTrustedTestFixtures.fromProviderRelation(song, ref))
    }

    private fun page(total: Int, ver: Long, id: Int?): String {
        val info = if (id == null) "" else """{"video_id":$id,"is_short":0,"provider":"A","video_name":"M"}"""
        return """{"status":1,"error_code":0,"data":{"ver":$ver,"ctotal":$total,"info":[$info]}}"""
    }
}
