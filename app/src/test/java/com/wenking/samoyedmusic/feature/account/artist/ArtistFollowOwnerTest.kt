package com.wenking.samoyedmusic.feature.account.artist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArtistFollowOwnerTest {
    @Test
    fun accountSwitchLogoutBackendSwitchAndSessionChangeCannotPublishStaleRelation() {
        assertStaleDiscard { context("user-b", 1, KugouSessionNamespace.STANDARD) }
        assertStaleDiscard { null }
        assertStaleDiscard { context("user-a", 1, KugouSessionNamespace.LITE) }
        assertStaleDiscard { context("user-a", 2, KugouSessionNamespace.STANDARD) }
    }

    @Test
    fun followAndUnfollowExposeImmediateVisualIntentBeforeAnyNetworkRead() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("user-a", 1, KugouSessionNamespace.STANDARD)
        val read = object : ArtistFollowReadRepository {
            override suspend fun readExact(
                context: AuthenticatedRequestContext, target: ArtistFollowTarget,
            ): ArtistFollowRelationState = error("No read before synchronous feedback")
            override suspend fun readAll(
                context: AuthenticatedRequestContext, pageSize: Int,
            ) = ArtistFollowSnapshotResult.Incomplete
        }
        val owner = ArtistFollowOwner(
            readRepository = read,
            writeRepository = KugouArtistFollowRepository(read) { it === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.follow(target())
        assertEquals(ArtistFollowRelationState.Followed, (owner.state as ArtistFollowOwnerState.Pending).desired)
        owner.unfollow(target())
        assertEquals(ArtistFollowRelationState.NotFollowed, (owner.state as ArtistFollowOwnerState.Pending).desired)
        // No dispatch until coroutine scheduling; no local state is server truth.
    }

    @Test
    fun currentAuthorityPublishesExactRelation() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("user-a", 1, KugouSessionNamespace.STANDARD)
        val read = object : ArtistFollowReadRepository {
            override suspend fun readExact(
                context: AuthenticatedRequestContext,
                target: ArtistFollowTarget,
            ) = ArtistFollowRelationState.Followed

            override suspend fun readAll(
                context: AuthenticatedRequestContext,
                pageSize: Int,
            ) = ArtistFollowSnapshotResult.Incomplete
        }
        val owner = ArtistFollowOwner(
            readRepository = read,
            writeRepository = KugouArtistFollowRepository(read) { candidate -> candidate === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()

        val state = owner.state as ArtistFollowOwnerState.Relation
        assertEquals(ArtistFollowRelationState.Followed, state.state)
    }

    @Test
    fun lastConfirmedRelationIsClearedAcrossAccountAuthorityAndCannotLeakOnFailedRead() {
        val scope = TestScope(StandardTestDispatcher())
        val accountA = context("user-a", 7, KugouSessionNamespace.STANDARD)
        val accountB = context("user-b", 8, KugouSessionNamespace.STANDARD)
        var current = accountA
        val read = object : ArtistFollowReadRepository {
            override suspend fun readExact(
                context: AuthenticatedRequestContext,
                target: ArtistFollowTarget,
            ) = if (context.accountIdentity == accountA.accountIdentity) {
                ArtistFollowRelationState.Followed
            } else {
                ArtistFollowRelationState.Unknown
            }

            override suspend fun readAll(
                context: AuthenticatedRequestContext,
                pageSize: Int,
            ) = ArtistFollowSnapshotResult.Incomplete
        }
        val owner = ArtistFollowOwner(
            readRepository = read,
            writeRepository = KugouArtistFollowRepository(read) { it === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertEquals(ArtistFollowRelationState.Followed, owner.lastConfirmedState(target()))

        current = accountB
        assertEquals(ArtistFollowOwnerState.Idle, owner.projectedState(target()))
        owner.refreshAuthBinding()
        assertEquals(null, owner.lastConfirmedState(target()))
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertTrue(owner.state is ArtistFollowOwnerState.Failed)
        assertEquals(null, owner.lastConfirmedState(target()))
    }

    @Test
    fun backendAuthorityRevisionChangeProjectsIdleBeforeRefreshEffectRuns() {
        val scope = TestScope(StandardTestDispatcher())
        val current = context("user-a", 9, KugouSessionNamespace.STANDARD)
        var revision = 11L
        val read = object : ArtistFollowReadRepository {
            override suspend fun readExact(
                context: AuthenticatedRequestContext,
                target: ArtistFollowTarget,
            ) = ArtistFollowRelationState.Followed

            override suspend fun readAll(
                context: AuthenticatedRequestContext,
                pageSize: Int,
            ) = ArtistFollowSnapshotResult.Incomplete
        }
        val owner = ArtistFollowOwner(
            readRepository = read,
            writeRepository = KugouArtistFollowRepository(read) { it === current },
            currentContext = { current },
            requestScope = scope,
            currentBackendAuthorityRevision = { revision },
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertTrue(owner.projectedState(target()) is ArtistFollowOwnerState.Relation)
        assertEquals(ArtistFollowRelationState.Followed, owner.lastConfirmedState(target()))

        revision++

        assertEquals(ArtistFollowOwnerState.Idle, owner.projectedState(target()))
        assertEquals(null, owner.lastConfirmedState(target()))
    }

    @Test
    fun rejectedUnfollowKeepsLastConfirmedFollowedRelationForUiRollback() {
        val scope = TestScope(StandardTestDispatcher())
        var writes = 0
        val current = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "artist-rollback"),
            sessionGeneration = SessionGeneration(45, KugouSessionNamespace.STANDARD),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = AuthenticatedRequestExecutor {
                writes++
                com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(
                    200,
                    """{"status":0,"error_code":1}""",
                )
            },
            sessionNamespace = KugouSessionNamespace.STANDARD,
        )
        val reader = object : ArtistFollowReadRepository {
            override suspend fun readExact(
                context: AuthenticatedRequestContext,
                target: ArtistFollowTarget,
            ) = ArtistFollowRelationState.Followed

            override suspend fun readAll(
                context: AuthenticatedRequestContext,
                pageSize: Int,
            ) = ArtistFollowSnapshotResult.Incomplete
        }
        val owner = ArtistFollowOwner(
            readRepository = reader,
            writeRepository = KugouArtistFollowRepository(reader) { it === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.advanceUntilIdle()
        assertEquals(ArtistFollowRelationState.Followed, owner.lastConfirmedState(target()))

        owner.unfollow(target())
        scope.advanceUntilIdle()

        assertTrue(owner.state is ArtistFollowOwnerState.Failed)
        assertEquals(ArtistFollowRelationState.Followed, owner.lastConfirmedState(target()))
        assertEquals(1, writes)
    }

    private fun assertStaleDiscard(replacement: () -> AuthenticatedRequestContext?) {
        val scope = TestScope(StandardTestDispatcher())
        val original = context("user-a", 1, KugouSessionNamespace.STANDARD)
        var current: AuthenticatedRequestContext? = original
        val pending = CompletableDeferred<ArtistFollowRelationState>()
        val read = object : ArtistFollowReadRepository {
            override suspend fun readExact(
                context: AuthenticatedRequestContext,
                target: ArtistFollowTarget,
            ): ArtistFollowRelationState = pending.await()

            override suspend fun readAll(
                context: AuthenticatedRequestContext,
                pageSize: Int,
            ) = ArtistFollowSnapshotResult.Incomplete
        }
        val owner = ArtistFollowOwner(
            readRepository = read,
            writeRepository = KugouArtistFollowRepository(read) { candidate -> candidate === current },
            currentContext = { current },
            requestScope = scope,
        )
        owner.refreshAuthBinding()
        owner.refresh(target())
        scope.runCurrent()
        assertTrue(owner.state is ArtistFollowOwnerState.Pending)

        current = replacement()
        owner.refreshAuthBinding()
        assertEquals(ArtistFollowOwnerState.Idle, owner.state)
        pending.complete(ArtistFollowRelationState.Followed)
        scope.advanceUntilIdle()
        assertEquals(ArtistFollowOwnerState.Idle, owner.state)
    }

    private fun target() = requireNotNull(
        ArtistFollowTarget.from(
            RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Artist,
                "3520",
            ),
        ),
    )

    private fun context(
        user: String,
        generation: Long,
        namespace: KugouSessionNamespace,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("Owner test must not dispatch provider wire") },
        sessionNamespace = namespace,
    )
}
