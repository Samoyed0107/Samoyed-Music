package com.wenking.samoyedmusic.feature.account.mvcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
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

class MvCollectWriteRepositoryTest {
    @Test
    fun successfulAckNeedsNoCollectionReadAndErrorCodeCannotBeIgnored() = runBlocking {
        val noReads = object : MvCollectReadStateRepository {
            override suspend fun readState(context: AuthenticatedRequestContext, target: MvCollectIdentity): MvCollectState =
                error("A fresh MV intent must not scan the collection list")
        }
        val accepted = context("""{"status":1,"error_code":0}""")
        assertEquals(MvCollectWriteOutcome.Succeeded(MvCollectState.Collected),
            repository(noReads).collect(accepted.context, target()))
        assertEquals(1, accepted.requests.size)
        val rejected = context("""{"status":1,"error_code":9}""")
        assertTrue(repository(noReads).collect(rejected.context, target()) is MvCollectWriteOutcome.Failed)
        assertEquals(1, rejected.requests.size)
    }

    @Test
    fun initialUnknownOrStaleCollectedListCannotBlockExplicitIntent() = runBlocking {
        for (oldState in MvCollectState.entries) {
            val fixture = context()
            assertEquals(MvCollectWriteOutcome.Succeeded(MvCollectState.Collected),
                repository(sequenceReader(oldState)).collect(fixture.context, target()))
            assertEquals(1, fixture.requests.size)
        }
    }

    @Test
    fun collectOneMutationThenSemanticAck() = runBlocking {
        val fixture = context("""{"status":1}""")
        val outcome = repository(sequenceReader(MvCollectState.NotCollected, MvCollectState.Collected))
            .collect(fixture.context, target())
        assertEquals(MvCollectWriteOutcome.Succeeded(MvCollectState.Collected), outcome)
        assertEquals(1, fixture.requests.size)
        assertEquals(MV_COLLECT_MUTATE_PURPOSE, fixture.requests.single().purpose)
        assertTrue(requireNotNull(fixture.requests.single().body).contains("\"ctype\":2"))
        assertTrue(requireNotNull(fixture.requests.single().body).contains("\"obj_id\":3520"))
    }

    @Test
    fun cancelUsesSemanticAckWithoutReadback() = runBlocking {
        val fixture = context("""{"status":1}""")
        val outcome = repository(sequenceReader(MvCollectState.Collected, MvCollectState.NotCollected))
            .cancel(fixture.context, target())
        assertEquals(MvCollectWriteOutcome.Succeeded(MvCollectState.NotCollected), outcome)
        assertEquals(MV_CANCEL_MUTATE_PURPOSE, fixture.requests.single().purpose)
    }

    @Test
    fun explicitRejectFailsButUnknownAckStaysAmbiguous() = runBlocking {
        val rejected = context("""{"status":0}""")
        val rejectedOutcome = repository(
            sequenceReader(MvCollectState.NotCollected, MvCollectState.NotCollected),
        ).collect(rejected.context, target())
        assertEquals(
            MvCollectWriteOutcome.Failed(
                MvCollectWriteFailure.ExplicitProviderReject,
            ),
            rejectedOutcome,
        )
        val unknown = context("""{"oops":1}""")
        assertTrue(
            repository(sequenceReader(MvCollectState.NotCollected, MvCollectState.NotCollected))
                .collect(unknown.context, target()) is MvCollectWriteOutcome.Ambiguous,
        )
    }

    @Test
    fun responseLossStaysAmbiguousAndNeverRetries() = runBlocking {
        val fixture = context(throwOnMutation = true)
        val outcome = repository(sequenceReader(MvCollectState.NotCollected, MvCollectState.Collected))
            .collect(fixture.context, target())
        assertTrue(outcome is MvCollectWriteOutcome.Ambiguous)
        assertEquals(1, fixture.requests.size)
    }

    @Test
    fun unknownAckDoesNotReadOrReplayEvenWhenListWouldLookSuccessful() = runBlocking {
        val fixture = context("{}")
        var reads = 0
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(context: AuthenticatedRequestContext, target: MvCollectIdentity): MvCollectState {
                reads++
                return MvCollectState.Collected
            }
        }
        assertTrue(repository(reader).collect(fixture.context, target()) is MvCollectWriteOutcome.Ambiguous)
        assertEquals(0, reads)
        assertEquals(1, fixture.requests.size)
        val unresolved = context("{}")
        val neverSettles = repository(sequenceReader(MvCollectState.NotCollected))
        assertTrue(neverSettles.collect(unresolved.context, target()) is MvCollectWriteOutcome.Ambiguous)
        assertTrue(neverSettles.collect(unresolved.context, target()) is MvCollectWriteOutcome.Ambiguous)
        // Explicit later user retry is allowed; no automatic replay occurs.
        assertEquals(2, unresolved.requests.size)
    }

    @Test
    fun closedProviderGateStopsBeforeReadOrWrite() = runBlocking {
        var reads = 0
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(context: AuthenticatedRequestContext, target: MvCollectIdentity): MvCollectState {
                reads += 1
                return MvCollectState.NotCollected
            }
        }
        val fixture = context()
        val repo = KugouMvCollectWriteRepository(
            profile = MvCollectBackendProfile.Standard1005_20489,
            gate = MvCollectProviderGate.CLOSED,
            reader = reader,
            isContextCurrent = { true },
        )
        assertEquals(
            MvCollectWriteOutcome.Failed(MvCollectWriteFailure.ProviderGateClosed),
            repo.collect(fixture.context, target()),
        )
        assertEquals(0, reads)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test
    fun staleSessionAfterMutationCannotReadbackOrPublishSuccess() = runBlocking {
        var current = true
        var reads = 0
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(context: AuthenticatedRequestContext, target: MvCollectIdentity): MvCollectState {
                reads += 1
                return MvCollectState.NotCollected
            }
        }
        val fixture = context("""{"status":1}""", onMutation = { current = false })
        val repo = KugouMvCollectWriteRepository(
            profile = MvCollectBackendProfile.Standard1005_20489,
            gate = openGate(),
            reader = reader,
            isContextCurrent = { current },
        )
        assertTrue(repo.collect(fixture.context, target()) is MvCollectWriteOutcome.Ambiguous)
        assertEquals(0, reads)
        assertEquals(1, fixture.requests.size)
    }

    private fun repository(reader: MvCollectReadStateRepository) =
        KugouMvCollectWriteRepository(
            profile = MvCollectBackendProfile.Standard1005_20489,
            gate = openGate(),
            reader = reader,
            isContextCurrent = { true },
        )

    private fun openGate() = MvCollectProviderGate(
        readAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
        collectAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
        cancelAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
    )

    private fun sequenceReader(vararg states: MvCollectState): MvCollectReadStateRepository {
        val queue = ArrayDeque(states.toList())
        return object : MvCollectReadStateRepository {
            override suspend fun readState(context: AuthenticatedRequestContext, target: MvCollectIdentity): MvCollectState =
                queue.removeFirst()
        }
    }

    private data class Fixture(
        val context: AuthenticatedRequestContext,
        val requests: MutableList<AuthenticatedRequest>,
    )

    private fun context(
        body: String = """{"status":1}""",
        throwOnMutation: Boolean = false,
        onMutation: () -> Unit = {},
    ): Fixture {
        val requests = mutableListOf<AuthenticatedRequest>()
        val executor = AuthenticatedRequestExecutor { request ->
            requests += request
            onMutation()
            if (throwOnMutation) throw java.io.IOException("synthetic response loss")
            AuthenticatedResponse(200, body)
        }
        return Fixture(
            AuthenticatedRequestContext(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
                sessionGeneration = SessionGeneration(1, KugouSessionNamespace.STANDARD),
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
                executor = executor,
                sessionNamespace = KugouSessionNamespace.STANDARD,
            ),
            requests,
        )
    }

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
}
