package com.wenking.samoyedmusic.feature.cloud.provider

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCapacityStateOwnerTest {
    @Test
    fun lateOldBackendResponseCannotOverwriteNewAuthority() = runBlocking {
        val standard = context(KugouSessionNamespace.STANDARD, generation = 1)
        val lite = context(KugouSessionNamespace.LITE, generation = 2)
        var current: AuthenticatedRequestContext? = standard
        val pending = mutableListOf<CompletableDeferred<CloudCapacityResult>>()
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { _, _ ->
                CompletableDeferred<CloudCapacityResult>().also(pending::add).await()
            },
            currentContext = { current },
            requestScope = this,
        )

        owner.refresh()
        yield()
        current = lite
        owner.refreshAuthBinding()
        owner.refresh()
        yield()

        pending[0].complete(success(standard, used = 10, total = 100))
        yield()
        assertEquals(CloudCapacityState.Loading(lite.accountIdentity, lite.sessionGeneration), owner.state)

        pending[1].complete(success(lite, used = 20, total = 200))
        yield()
        val available = owner.state as CloudCapacityState.Available
        assertEquals(KugouSessionNamespace.LITE, available.snapshot.sessionNamespace)
        assertEquals(20L, available.snapshot.usedBytes)
    }

    @Test
    fun foregroundRefreshUsesTtlAndManualRefreshRemainsAvailable() = runBlocking {
        val current = context(KugouSessionNamespace.STANDARD, generation = 3)
        var now = 1_000L
        var calls = 0
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { context, _ ->
                calls++
                success(context, used = calls.toLong(), total = 100)
            },
            currentContext = { current },
            requestScope = this,
            clockMillis = { now },
        )

        owner.refresh()
        yield()
        assertEquals(1, calls)
        now += CloudCapacityStateOwner.CAPACITY_FRESHNESS_TTL_MS / 2
        owner.refreshIfStale()
        yield()
        assertEquals(1, calls)

        now += CloudCapacityStateOwner.CAPACITY_FRESHNESS_TTL_MS
        owner.refreshIfStale()
        yield()
        assertEquals(2, calls)

        owner.refresh()
        yield()
        assertEquals(3, calls)
    }

    @Test
    fun confirmedMutationDuringInflightRefreshSchedulesOneFreshRead() = runBlocking {
        val current = context(KugouSessionNamespace.STANDARD, generation = 3)
        val releaseFirst = CompletableDeferred<Unit>()
        var providerUsed = 10L
        var calls = 0
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { requestContext, _ ->
                calls++
                val capturedUsed = providerUsed
                if (calls == 1) releaseFirst.await()
                success(requestContext, used = capturedUsed, total = 100)
            },
            currentContext = { current },
            requestScope = this,
        )

        owner.refresh()
        yield()
        providerUsed = 20L
        repeat(5) { owner.refreshAfterConfirmedMutation() }
        releaseFirst.complete(Unit)
        repeat(4) { yield() }

        assertEquals(2, calls)
        val available = owner.state as CloudCapacityState.Available
        assertEquals(20L, available.snapshot.usedBytes)
    }

    @Test
    fun failedInflightRefreshStillRunsPendingMutationRefresh() = runBlocking {
        val current = context(KugouSessionNamespace.STANDARD, generation = 4)
        val releaseFirst = CompletableDeferred<Unit>()
        var calls = 0
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { requestContext, _ ->
                calls++
                if (calls == 1) {
                    releaseFirst.await()
                    CloudCapacityResult.Failure(CloudCapacityFailure.Network)
                } else {
                    success(requestContext, used = 20, total = 100)
                }
            },
            currentContext = { current },
            requestScope = this,
        )

        owner.refresh()
        yield()
        owner.refreshAfterConfirmedMutation()
        releaseFirst.complete(Unit)
        repeat(4) { yield() }

        assertEquals(2, calls)
        val available = owner.state as CloudCapacityState.Available
        assertEquals(20L, available.snapshot.usedBytes)
    }

    @Test
    fun ordinaryRefreshBurstWhileInflightRemainsDeduplicated() = runBlocking {
        val current = context(KugouSessionNamespace.STANDARD, generation = 5)
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { requestContext, _ ->
                calls++
                release.await()
                success(requestContext, used = 10, total = 100)
            },
            currentContext = { current },
            requestScope = this,
        )

        owner.refresh()
        yield()
        repeat(25) { owner.refresh() }
        release.complete(Unit)
        repeat(3) { yield() }

        assertEquals(1, calls)
    }

    @Test
    fun sessionChangeClearsOldPendingMutationRefresh() = runBlocking {
        val first = context(KugouSessionNamespace.STANDARD, generation = 6)
        val second = context(KugouSessionNamespace.STANDARD, generation = 7)
        var current: AuthenticatedRequestContext? = first
        val pending = mutableListOf<CompletableDeferred<CloudCapacityResult>>()
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { _, _ ->
                CompletableDeferred<CloudCapacityResult>().also(pending::add).await()
            },
            currentContext = { current },
            requestScope = this,
        )

        owner.refresh()
        yield()
        owner.refreshAfterConfirmedMutation()
        current = second
        owner.refreshAuthBinding()
        owner.refresh()
        yield()

        assertEquals(2, pending.size)
        pending[1].complete(success(second, used = 30, total = 100))
        repeat(3) { yield() }

        assertEquals(2, pending.size)
        val available = owner.state as CloudCapacityState.Available
        assertEquals(second.sessionGeneration, available.snapshot.sessionGeneration)
        assertEquals(30L, available.snapshot.usedBytes)
    }

    @Test
    fun backendChangeClearsOldPendingMutationRefresh() = runBlocking {
        val standard = context(KugouSessionNamespace.STANDARD, generation = 8)
        val lite = context(KugouSessionNamespace.LITE, generation = 9)
        var current: AuthenticatedRequestContext? = standard
        val pending = mutableListOf<CompletableDeferred<CloudCapacityResult>>()
        val owner = CloudCapacityStateOwner(
            repository = CloudCapacityRepository { _, _ ->
                CompletableDeferred<CloudCapacityResult>().also(pending::add).await()
            },
            currentContext = { current },
            requestScope = this,
        )

        owner.refresh()
        yield()
        owner.refreshAfterConfirmedMutation()
        current = lite
        owner.refreshAuthBinding()
        owner.refresh()
        yield()

        assertEquals(2, pending.size)
        pending[1].complete(success(lite, used = 40, total = 100))
        repeat(3) { yield() }

        assertEquals(2, pending.size)
        val available = owner.state as CloudCapacityState.Available
        assertEquals(KugouSessionNamespace.LITE, available.snapshot.sessionNamespace)
        assertEquals(lite.sessionGeneration, available.snapshot.sessionGeneration)
        assertEquals(40L, available.snapshot.usedBytes)
    }

    @Test
    fun partialUnavailableAndErrorStayDisplayOnlyStates() = runBlocking {
        val current = context(KugouSessionNamespace.LITE, generation = 4)
        suspend fun stateFor(result: CloudCapacityResult): CloudCapacityState {
            val owner = CloudCapacityStateOwner(
                repository = CloudCapacityRepository { _, _ -> result },
                currentContext = { current },
                requestScope = this,
            )
            owner.refresh()
            yield()
            return owner.state
        }

        assertTrue(
            stateFor(
                CloudCapacityResult.Success(
                    CloudCapacitySnapshot(
                        current.accountIdentity,
                        current.sessionNamespace,
                        current.sessionGeneration,
                        usedBytes = 10,
                        totalBytes = null,
                    ),
                ),
            ) is CloudCapacityState.Partial,
        )
        assertTrue(stateFor(CloudCapacityResult.Unavailable) is CloudCapacityState.Unavailable)
        assertTrue(
            stateFor(CloudCapacityResult.Failure(CloudCapacityFailure.Network)) is CloudCapacityState.Error,
        )
    }

    private fun success(
        context: AuthenticatedRequestContext,
        used: Long,
        total: Long,
    ) = CloudCapacityResult.Success(
        CloudCapacitySnapshot(
            accountIdentity = context.accountIdentity,
            sessionNamespace = context.sessionNamespace,
            sessionGeneration = context.sessionGeneration,
            usedBytes = used,
            totalBytes = total,
        ),
    )

    private fun context(
        namespace: KugouSessionNamespace,
        generation: Long,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "same-user"),
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("not used") },
        sessionNamespace = namespace,
    )
}
