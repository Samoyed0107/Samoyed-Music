package com.wenking.samoyedmusic.feature.account.mvcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MvCollectOwnerTest {
    @Test
    fun rejectedCancelPreservesAuthoritativeCollectedStateForNextToggle() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("mv-cancel-reject", 17, KugouSessionNamespace.STANDARD)
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext,
                target: MvCollectIdentity,
            ) = MvCollectState.Collected
        }
        val rejectingContext = AuthenticatedRequestContext(
            accountIdentity = current.accountIdentity,
            sessionGeneration = current.sessionGeneration,
            provider = current.provider,
            deviceContext = current.deviceContext,
            executor = AuthenticatedRequestExecutor {
                com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(
                    200,
                    """{"status":0}""",
                )
            },
            sessionNamespace = current.sessionNamespace,
        )
        val owner = MvCollectOwner(
            reader = reader,
            writer = writer(reader) { candidate -> candidate === rejectingContext },
            currentContext = { rejectingContext },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        owner.cancel(target())
        scope.advanceUntilIdle()

        val failed = owner.state as MvCollectOwnerState.Failed
        assertEquals(MvCollectWriteFailure.ExplicitProviderReject, failed.failure)
        assertEquals(MvCollectState.Collected, failed.observedState)
    }


    @Test
    fun accountSwitchLogoutBackendSwitchAndSessionChangeCannotPublishStaleRelation() {
        assertStaleDiscard { context("user-b", 1, KugouSessionNamespace.STANDARD) }
        assertStaleDiscard { null }
        assertStaleDiscard { context("user-a", 1, KugouSessionNamespace.LITE) }
        assertStaleDiscard { context("user-a", 2, KugouSessionNamespace.STANDARD) }
    }

    @Test
    fun collectAndCancelExposeImmediateVisualIntentWithoutClaimingProviderSuccess() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("user-a", 1, KugouSessionNamespace.STANDARD)
        val read = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext, target: MvCollectIdentity,
            ): MvCollectState = error("Must not read before immediate Pending feedback")
        }
        val owner = MvCollectOwner(
            reader = read,
            writer = writer(read) { it === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.collect(target())
        assertEquals(MvCollectState.Collected, (owner.state as MvCollectOwnerState.Pending).desired)
        owner.cancel(target())
        assertEquals(MvCollectState.Collected, (owner.state as MvCollectOwnerState.Pending).desired) // duplicate blocked
    }

    @Test
    fun currentAuthorityPublishesRelation() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("user-a", 1, KugouSessionNamespace.STANDARD)
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext,
                target: MvCollectIdentity,
            ) = MvCollectState.Collected
        }
        val owner = MvCollectOwner(
            reader = reader,
            writer = writer(reader) { candidate -> candidate === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()

        val state = owner.state as MvCollectOwnerState.Relation
        assertEquals(MvCollectState.Collected, state.state)
    }

    @Test
    fun lastConfirmedRelationIsClearedAcrossAccountAuthorityAndCannotLeakOnFailedRead() {
        val scope = TestScope(StandardTestDispatcher())
        val accountA = context("user-a", 7, KugouSessionNamespace.STANDARD)
        val accountB = context("user-b", 8, KugouSessionNamespace.STANDARD)
        var current = accountA
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext,
                target: MvCollectIdentity,
            ) = if (context.accountIdentity == accountA.accountIdentity) {
                MvCollectState.Collected
            } else {
                MvCollectState.Unknown
            }
        }
        val owner = MvCollectOwner(
            reader = reader,
            writer = writer(reader) { it === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertEquals(MvCollectState.Collected, owner.lastConfirmedState(target()))

        current = accountB
        assertEquals(MvCollectOwnerState.Idle, owner.projectedState(target()))
        owner.refreshAuthBinding()
        assertEquals(null, owner.lastConfirmedState(target()))
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertTrue(owner.state is MvCollectOwnerState.Failed)
        assertEquals(null, owner.lastConfirmedState(target()))
    }

    @Test
    fun backendAuthorityRevisionChangeProjectsIdleBeforeRefreshEffectRuns() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("user-a", 9, KugouSessionNamespace.STANDARD)
        var revision = 11L
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext,
                target: MvCollectIdentity,
            ) = MvCollectState.Collected
        }
        val owner = MvCollectOwner(
            reader = reader,
            writer = writer(reader) { it === current },
            currentContext = { current },
            requestScope = scope,
            currentBackendAuthorityRevision = { revision },
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertTrue(owner.projectedState(target()) is MvCollectOwnerState.Relation)
        assertEquals(MvCollectState.Collected, owner.lastConfirmedState(target()))

        revision++

        assertEquals(MvCollectOwnerState.Idle, owner.projectedState(target()))
        assertEquals(null, owner.lastConfirmedState(target()))
    }

    @Test
    fun acceptedMvWriteUpdatesCurrentUiWithoutAnyCollectionScan() {
        for (desired in listOf(MvCollectState.Collected, MvCollectState.NotCollected)) {
            val scope = TestScope(StandardTestDispatcher())
            val before = if (desired == MvCollectState.Collected) MvCollectState.NotCollected
                else MvCollectState.Collected
            val sequence = ArrayDeque(listOf(before, before, desired))
            var reads = 0
            var writes = 0
            val reader = object : MvCollectReadStateRepository {
                override suspend fun readState(
                    context: AuthenticatedRequestContext,
                    target: MvCollectIdentity,
                ): MvCollectState {
                    reads++
                    return sequence.removeFirst()
                }
            }
            val current = AuthenticatedRequestContext(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "mv-settle"),
                sessionGeneration = SessionGeneration(18, KugouSessionNamespace.STANDARD),
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
                executor = AuthenticatedRequestExecutor { _ ->
                    writes++
                    com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(200, """{"status":1}""")
                },
                sessionNamespace = KugouSessionNamespace.STANDARD,
            )
            val owner = MvCollectOwner(
                reader = reader,
                writer = writer(reader) { candidate -> candidate === current },
                currentContext = { current },
                requestScope = scope,
            )
            owner.refreshAuthBinding()
            if (desired == MvCollectState.Collected) owner.collect(target()) else owner.cancel(target())
            scope.advanceUntilIdle()
            val resolved = owner.state as MvCollectOwnerState.Relation
            assertEquals(desired, resolved.state)
            assertEquals(0, reads) // no pre/post/delayed scan
            assertEquals(1, writes) // never retry Provider mutation
        }
    }

    @Test
    fun rejectedCancelKeepsLastConfirmedCollectedRelationForUiRollback() {
        val scope = TestScope(StandardTestDispatcher())
        var writes = 0
        val current = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "mv-rollback"),
            sessionGeneration = SessionGeneration(44, KugouSessionNamespace.STANDARD),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = AuthenticatedRequestExecutor {
                writes++
                com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(
                    200,
                    """{"status":0}""",
                )
            },
            sessionNamespace = KugouSessionNamespace.STANDARD,
        )
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext,
                target: MvCollectIdentity,
            ) = MvCollectState.Collected
        }
        val owner = MvCollectOwner(
            reader = reader,
            writer = writer(reader) { it === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertEquals(MvCollectState.Collected, owner.lastConfirmedState(target()))

        owner.cancel(target())
        scope.advanceUntilIdle()

        assertTrue(owner.state is MvCollectOwnerState.Failed)
        assertEquals(MvCollectState.Collected, owner.lastConfirmedState(target()))
        assertEquals(1, writes)
    }

    private fun assertStaleDiscard(replacement: () -> AuthenticatedRequestContext?) {
        val scope = TestScope(StandardTestDispatcher())
        val original = context("user-a", 1, KugouSessionNamespace.STANDARD)
        var current: AuthenticatedRequestContext? = original
        val pending = CompletableDeferred<MvCollectState>()
        val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(
                context: AuthenticatedRequestContext,
                target: MvCollectIdentity,
            ): MvCollectState = pending.await()
        }
        val owner = MvCollectOwner(
            reader = reader,
            writer = writer(reader) { candidate -> candidate === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.runCurrent()
        assertTrue(owner.state is MvCollectOwnerState.Pending)

        current = replacement()
        owner.refreshAuthBinding()
        assertEquals(MvCollectOwnerState.Idle, owner.state)
        pending.complete(MvCollectState.Collected)
        scope.advanceUntilIdle()
        assertEquals(MvCollectOwnerState.Idle, owner.state)
    }

    private fun writer(
        reader: MvCollectReadStateRepository,
        current: (AuthenticatedRequestContext) -> Boolean,
    ) = KugouMvCollectWriteRepository(
        profile = MvCollectBackendProfile.Standard1005_20489,
        gate = MvCollectProviderGate(
            readAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
            collectAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
            cancelAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
        ),
        reader = reader,
        isContextCurrent = current,
    )

    private fun target(): MvCollectIdentity {
        val song = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "7")
        val video = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "3520")
        val repository = VideoRelationRepository {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(song to listOf(SongVideoRelation(song, video))),
                    renditionsByVideo = emptyMap(),
                ),
            )
        }
        return runBlocking {
            requireNotNull(MvCollectTrustedTestFixtures.fromProviderRelation(song, video))
        }
    }

    private fun context(
        user: String,
        generation: Long,
        namespace: KugouSessionNamespace,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("Owner test must not dispatch Provider wire") },
        sessionNamespace = namespace,
    )
}
