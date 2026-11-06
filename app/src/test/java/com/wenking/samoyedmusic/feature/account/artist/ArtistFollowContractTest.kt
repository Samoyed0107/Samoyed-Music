package com.wenking.samoyedmusic.feature.account.artist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistFollowContractTest {
    @Test
    fun target_requiresExactPositiveKugouArtistIdentity() {
        assertNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        assertNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "3520")))
        assertNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "0")))
        assertNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "name-only")))
    }

    @Test
    fun exactParser_acceptsOnlyLiteralIntegerZeroOrOne() {
        assertEquals(ArtistFollowRelationState.Followed, ArtistFollowResponseParser.exact("""{"status":1,"error_code":0,"data":{"is_follow":1}}"""))
        assertEquals(ArtistFollowRelationState.NotFollowed, ArtistFollowResponseParser.exact("""{"status":1,"error_code":0,"data":{"is_follow":0}}"""))
        listOf(
            """{"status":1,"error_code":0,"data":{"is_follow":"1"}}""",
            """{"status":1,"error_code":0,"data":{"is_follow":true}}""",
            """{"status":1,"error_code":0,"data":{"is_follow":1.0}}""",
            """{"status":1,"error_code":0,"data":{"is_follow":[]}}""",
            """{"status":1,"error_code":0,"data":{"is_follow":2}}""",
            """{"status":1,"error_code":0,"data":{}}""",
            """{"status":0,"error_code":0,"data":{"is_follow":0}}""",
            """{"status":1,"error_code":5,"data":{"is_follow":0}}""",
        ).forEach { json ->
            assertEquals(ArtistFollowRelationState.Unknown, ArtistFollowResponseParser.exact(json))
        }
    }

    @Test
    fun liteArtist_exactFollowAndListNeverDispatchToStandardBackend() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(
            ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520"),
        ))
        val payloads = ArrayDeque(listOf(
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
            """{"status":1,"error_code":0}""",
            """{"status":1,"error_code":0,"data":{"is_follow":1}}""",
        ))
        val requests = mutableListOf<AuthenticatedRequest>()
        val executor = AuthenticatedRequestExecutor { request ->
            requests += request
            AuthenticatedResponse(200, payloads.removeFirst())
        }
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(2, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = executor,
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val reader = KugouArtistFollowReadRepository(isContextCurrent = { true }, backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE)
        val writer = KugouArtistFollowRepository(reader, { true }, com.wenking.samoyedmusic.core.remote.KugouBackend.LITE)
        val outcome = writer.follow(context, target)
        assertEquals(ArtistFollowWriteOutcome.Succeeded(ArtistFollowRelationState.Followed), outcome)
        assertEquals(3, requests.size)
        assertEquals(listOf(
            ARTIST_FOLLOW_EXACT_READ_PURPOSE,
            ARTIST_FOLLOW_SINGER_PURPOSE,
            ARTIST_FOLLOW_EXACT_READ_PURPOSE,
        ), requests.map { it.purpose })
        assertTrue(requests.all { it.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE })
        assertTrue(payloads.isEmpty())
    }

    @Test
    fun fullList_mixedRowsCompleteAndDuplicatesOrDriftFailClosed() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        val complete = queueContext(
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[{"iden_type":0,"userid":9},{"iden_type":1,"singerid":3520,"singername":"示例歌手"}]}}""",
        )
        val completeResult = KugouArtistFollowReadRepository { true }.readAll(complete.context, pageSize = 30)
        assertTrue(completeResult is ArtistFollowSnapshotResult.Complete)
        val snapshot = (completeResult as ArtistFollowSnapshotResult.Complete).snapshot
        assertEquals(2, snapshot.rawCount)
        assertEquals(2, snapshot.total)
        assertEquals(7L, snapshot.listVersion)
        assertTrue(target in snapshot.followedArtists)
        assertEquals("示例歌手", snapshot.displayNamesBySingerId[3520L])

        val duplicate = queueContext(
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[{"iden_type":1,"singerid":3520},{"iden_type":1,"singerid":3520}]}}""",
        )
        assertTrue(KugouArtistFollowReadRepository { true }.readAll(duplicate.context, 30) is ArtistFollowSnapshotResult.Incomplete)

        val drift = queueContext(
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[{"iden_type":1,"singerid":3520}]}}""",
            """{"status":1,"data":{"total":2,"list_ver":8,"lists":[{"iden_type":0,"userid":9}]}}""",
        )
        assertTrue(KugouArtistFollowReadRepository { true }.readAll(drift.context, 1) is ArtistFollowSnapshotResult.Incomplete)
    }

    @Test
    fun fullList_incompleteTotalDriftAndMalformedIdentityNeverProveAbsence() = runBlocking {
        val incomplete = queueContext(
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[{"iden_type":0,"userid":9}]}}""",
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[]}}""",
        )
        assertTrue(KugouArtistFollowReadRepository { true }.readAll(incomplete.context, 1) is ArtistFollowSnapshotResult.Incomplete)

        val totalDrift = queueContext(
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[{"iden_type":0,"userid":9}]}}""",
            """{"status":1,"data":{"total":3,"list_ver":7,"lists":[{"iden_type":1,"singerid":3520}]}}""",
        )
        assertTrue(KugouArtistFollowReadRepository { true }.readAll(totalDrift.context, 1) is ArtistFollowSnapshotResult.Incomplete)

        val malformed = queueContext(
            """{"status":1,"data":{"total":1,"list_ver":7,"lists":[{"iden_type":1,"singerid":"3520"}]}}""",
        )
        assertTrue(KugouArtistFollowReadRepository { true }.readAll(malformed.context, 30) is ArtistFollowSnapshotResult.Incomplete)
    }

    @Test
    fun follow_preUnknownDoesNotWrite_andNoOpDoesNotWrite() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        val unknown = queueContext("""{"status":1,"error_code":0,"data":{"is_follow":"0"}}""")
        val repo = KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }
        val unknownOutcome = repo.follow(unknown.context, target)
        assertTrue(unknownOutcome is ArtistFollowWriteOutcome.Failed)
        assertEquals(1, unknown.requests.size)

        val already = queueContext("""{"status":1,"error_code":0,"data":{"is_follow":1}}""")
        assertEquals(ArtistFollowWriteOutcome.NoOpAlreadySatisfied, repo.follow(already.context, target))
        assertEquals(1, already.requests.size)
    }

    @Test
    fun follow_reconcilesAckAndNeverRetriesMutation() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        val queued = queueContext(
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
            """{"status":1,"error_code":0,"data":{"msg":"ok"}}""",
            """{"status":1,"error_code":0,"data":{"is_follow":1}}""",
        )
        val outcome = KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }.follow(queued.context, target)
        assertTrue(outcome is ArtistFollowWriteOutcome.Succeeded)
        assertEquals(3, queued.requests.size)
        assertEquals(1, queued.requests.count { it.purpose == ARTIST_FOLLOW_SINGER_PURPOSE })
    }

    @Test
    fun unknownAckPlusOldStateIsAmbiguous_explicitRejectPlusOldStateIsFailed() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        val unknown = queueContext(
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
            """{"garbled":""}""",
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
        )
        assertTrue(KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }.follow(unknown.context, target) is ArtistFollowWriteOutcome.Ambiguous)

        val rejected = queueContext(
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
            """{"status":0,"error_code":1234}""",
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
        )
        assertTrue(KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }.follow(rejected.context, target) is ArtistFollowWriteOutcome.Failed)

        val contradictory = queueContext(
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
            """{"status":1,"error_code":1234}""",
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
        )
        assertTrue(KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }.follow(contradictory.context, target) is ArtistFollowWriteOutcome.Ambiguous)
    }

    @Test
    fun unfollow_isMirrorContract_andNoOpNeverWrites() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        val noOp = queueContext("""{"status":1,"error_code":0,"data":{"is_follow":0}}""")
        val repo = KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }
        assertEquals(ArtistFollowWriteOutcome.NoOpAlreadySatisfied, repo.unfollow(noOp.context, target))
        assertEquals(1, noOp.requests.size)

        val changed = queueContext(
            """{"status":1,"error_code":0,"data":{"is_follow":1}}""",
            """{"status":1,"error_code":0}""",
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
        )
        assertTrue(repo.unfollow(changed.context, target) is ArtistFollowWriteOutcome.Succeeded)
        assertEquals(1, changed.requests.count { it.purpose == ARTIST_UNFOLLOW_SINGER_PURPOSE })
    }

    @Test
    fun responseLoss_neverRetriesMutation_andPostReadCanStillReconcileSuccess() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        val requests = mutableListOf<AuthenticatedRequest>()
        var call = 0
        val executor = AuthenticatedRequestExecutor { request ->
            requests += request
            call += 1
            when (call) {
                1 -> AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"is_follow":0}}""")
                2 -> throw java.io.IOException("synthetic response loss after single mutation")
                3 -> AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"is_follow":1}}""")
                else -> error("unexpected replay")
            }
        }
        val context = standardContext(executor)
        val outcome = KugouArtistFollowRepository(KugouArtistFollowReadRepository { true }) { true }.follow(context, target)
        assertTrue(outcome is ArtistFollowWriteOutcome.Succeeded)
        assertEquals(1, requests.count { it.purpose == ARTIST_FOLLOW_SINGER_PURPOSE })
        assertEquals(3, requests.size)
    }

    @Test
    fun staleAuthorityStopsPaginationAndMutationPublication() = runBlocking {
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520")))
        var current = true
        val paged = queueContext(
            """{"status":1,"data":{"total":2,"list_ver":7,"lists":[{"iden_type":1,"singerid":3520}]}}""",
            onExecute = { if (it == 1) current = false },
        )
        assertTrue(KugouArtistFollowReadRepository { current }.readAll(paged.context, 1) is ArtistFollowSnapshotResult.Incomplete)
        assertEquals(1, paged.requests.size)

        current = true
        val write = queueContext(
            """{"status":1,"error_code":0,"data":{"is_follow":0}}""",
            """{"status":1,"error_code":0}""",
            onExecute = { if (it == 2) current = false },
        )
        val outcome = KugouArtistFollowRepository(
            readRepository = KugouArtistFollowReadRepository { current },
            isContextCurrent = { current },
        ).follow(write.context, target)
        assertTrue(outcome is ArtistFollowWriteOutcome.Ambiguous)
        assertEquals(2, write.requests.size)
    }

    private data class QueueFixture(
        val context: AuthenticatedRequestContext,
        val requests: MutableList<AuthenticatedRequest>,
    )

    private fun queueContext(
        vararg bodies: String,
        onExecute: (Int) -> Unit = {},
    ): QueueFixture {
        val queue = ArrayDeque(bodies.toList())
        val requests = mutableListOf<AuthenticatedRequest>()
        val executor = AuthenticatedRequestExecutor { request ->
            requests += request
            onExecute(requests.size)
            AuthenticatedResponse(200, queue.removeFirst())
        }
        return QueueFixture(
            context = standardContext(executor),
            requests = requests,
        )
    }

    private fun standardContext(executor: AuthenticatedRequestExecutor) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionGeneration = SessionGeneration(1, KugouSessionNamespace.STANDARD),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = executor,
        sessionNamespace = KugouSessionNamespace.STANDARD,
    )

    private fun ref(provider: RemoteCatalogProvider, kind: RemoteCatalogEntityKind, id: String) =
        RemoteCatalogRef(provider, kind, id)
}
