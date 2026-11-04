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
    fun accountSwitchLogoutBackendSwitchAndSessionChangeCannotPublishStaleRelation() {
        assertStaleDiscard { context("user-b", 1, KugouSessionNamespace.STANDARD) }
        assertStaleDiscard { null }
        assertStaleDiscard { context("user-a", 1, KugouSessionNamespace.LITE) }
        assertStaleDiscard { context("user-a", 2, KugouSessionNamespace.STANDARD) }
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
            requireNotNull(MvCollectIdentity.fromProviderSongRelation(repository, song, video))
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
