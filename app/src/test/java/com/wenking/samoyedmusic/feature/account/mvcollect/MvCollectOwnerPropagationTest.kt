package com.wenking.samoyedmusic.feature.account.mvcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MvCollectOwnerPropagationTest {
    @Test
    fun singleAndFullscreenShareEntryReadAndNewEntryRefreshesAfterAcceptedWrite() {
        forEachRoute { fixture ->
            fixture.owner.refreshForEntry(fixture.target, "first-video-entry")
            fixture.scope.advanceUntilIdle()
            assertEquals(1, fixture.reads)
            fixture.owner.refreshForEntry(fixture.target, "first-video-entry")
            fixture.scope.advanceUntilIdle()
            assertEquals(1, fixture.reads)
            fixture.toggle()
            fixture.scope.advanceUntilIdle()
            assertEquals(fixture.desired, fixture.owner.lastConfirmedState(fixture.target))
            fixture.owner.refreshForEntry(fixture.target, "first-video-entry")
            fixture.scope.advanceUntilIdle()
            assertEquals(1, fixture.reads)
            assertEquals(fixture.desired, fixture.owner.lastConfirmedState(fixture.target))
            fixture.owner.refreshForEntry(fixture.target, "new-video-entry")
            fixture.scope.advanceUntilIdle()
            assertEquals(2, fixture.reads)
            assertEquals(fixture.before, fixture.owner.lastConfirmedState(fixture.target))
            assertEquals(1, fixture.posts)
        }
    }

    @Test
    fun acceptedWritesFinishWithoutWaitingForListOnBothBackendsAndDirections() {
        forEachRoute { fixture ->
            fixture.availableAt = 3_000L
            fixture.toggle()
            fixture.scope.runCurrent()
            fixture.scope.advanceUntilIdle()
            assertEquals(MvCollectOwnerState.Relation(fixture.target, fixture.desired), fixture.owner.state)
            assertEquals(1, fixture.posts)
        }
    }

    @Test
    fun sameTargetPageRefreshCannotReplacePendingMutationOrLoseFinalPublication() {
        forEachRoute { fixture ->
            fixture.availableAt = 3_000L
            fixture.toggle()
            val pending = fixture.owner.state
            fixture.owner.refresh(fixture.target)
            assertSame(pending, fixture.owner.state)
            fixture.scope.advanceUntilIdle()
            assertEquals(MvCollectOwnerState.Relation(fixture.target, fixture.desired), fixture.owner.state)
            assertEquals(1, fixture.posts)
        }
    }

    @Test
    fun backendRevisionChangeStopsFurtherConfirmationReadsAndPublication() {
        val fixture = Fixture(MvCollectBackendProfile.Standard1005_20489, MvCollectState.Collected)
        fixture.toggle()
        fixture.scope.runCurrent()
        val readsBeforeSwitch = fixture.reads
        fixture.revision++
        fixture.scope.advanceUntilIdle()
        assertEquals(readsBeforeSwitch, fixture.reads)
        assertEquals(MvCollectOwnerState.Idle, fixture.owner.projectedState(fixture.target))
        assertEquals(1, fixture.posts)
    }

    @Test
    fun unknownAckStopsImmediatelyWithoutPollingOrAnotherPost() {
        forEachRoute { fixture ->
            fixture.unknownAck = true
            fixture.toggle()
            fixture.scope.advanceUntilIdle()
            val outcome = fixture.owner.state as MvCollectOwnerState.Ambiguous
            assertEquals(fixture.desired, outcome.desired)
            assertEquals(0L, fixture.scope.testScheduler.currentTime)
            assertEquals(0, fixture.reads)
            assertEquals(1, fixture.posts)
        }
    }

    private fun forEachRoute(block: (Fixture) -> Unit) {
        for (profile in MvCollectBackendProfile.entries) {
            for (desired in listOf(MvCollectState.Collected, MvCollectState.NotCollected)) {
                block(Fixture(profile, desired))
            }
        }
    }

    internal class Fixture(
        profile: MvCollectBackendProfile,
        val desired: MvCollectState,
    ) {
        val scope = TestScope(StandardTestDispatcher())
        var availableAt = Long.MAX_VALUE
        var availableOnRead = Int.MAX_VALUE
        var posts = 0
        var reads = 0
        var revision = 0L
        var confirmationReadDelay = 0L
        var rejected = false
        var unknownAck = false
        val before = if (desired == MvCollectState.Collected) MvCollectState.NotCollected else MvCollectState.Collected
        val target = requireNotNull(MvCollectTrustedTestFixtures.fromProviderRelation(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "7"),
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "3520"),
        ))
        private val namespace = if (profile == MvCollectBackendProfile.Lite3116_11440) KugouSessionNamespace.LITE else KugouSessionNamespace.STANDARD
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "mv-propagation"),
            sessionGeneration = SessionGeneration(72, namespace),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = AuthenticatedRequestExecutor {
                posts++
                assertEquals("POST", it.method)
                assertTrue(it.body.orEmpty().contains("3520"))
                AuthenticatedResponse(200, if (rejected) """{"status":0}""" else if (unknownAck) "{}" else """{"status":1}""")
            },
            sessionNamespace = namespace,
        )
        private val reader = object : MvCollectReadStateRepository {
            override suspend fun readState(context: AuthenticatedRequestContext, target: MvCollectIdentity): MvCollectState {
                assertEquals(this@Fixture.context.accountIdentity, context.accountIdentity)
                assertEquals(this@Fixture.target, target)
                reads++
                if (reads > 3) delay(confirmationReadDelay)
                return if (posts > 0 &&
                    (scope.testScheduler.currentTime >= availableAt || reads >= availableOnRead)
                ) desired else before
            }
        }
        val owner = MvCollectOwner(
            reader = reader,
            writer = KugouMvCollectWriteRepository(
                profile, MvCollectProviderGate(setOf(profile), setOf(profile), setOf(profile)), reader,
                isContextCurrent = { it === context },
            ),
            currentContext = { context },
            requestScope = scope,
            currentBackendAuthorityRevision = { revision },
        ).also { it.refreshAuthBinding() }

        fun toggle() {
            if (posts == 0 && reads == 0) {
                owner.refresh(target)
                scope.advanceUntilIdle()
                reads = 0 // Count operation reads separately from the initial state.
            }
            if (desired == MvCollectState.Collected) owner.collect(target) else owner.cancel(target)
        }
    }
}
