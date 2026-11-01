package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.data.remote.kugou.BackendCloudPlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudPlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudC2PlaybackIsolationTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "17")

    @Test
    fun backendRepositoryRoutesSameUidByNamespaceAndRejectsCrossBackend() = runBlocking {
        var standardCalls = 0
        var liteCalls = 0
        val standard = CloudPlaybackSourceRepository { _, _ ->
            standardCalls++
            CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.SourceMissing)
        }
        val lite = CloudPlaybackSourceRepository { _, _ ->
            liteCalls++
            CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.SourceMissing)
        }
        val repository = BackendCloudPlaybackSourceRepository(standard, lite)
        val standardSource = source(KugouSessionNamespace.STANDARD)
        val liteSource = source(KugouSessionNamespace.LITE)

        repository.resolve(context(KugouSessionNamespace.STANDARD), standardSource)
        repository.resolve(context(KugouSessionNamespace.LITE), liteSource)
        assertEquals(1, standardCalls)
        assertEquals(1, liteCalls)

        val mismatch = repository.resolve(context(KugouSessionNamespace.LITE), standardSource)
            as CloudPlaybackSourceResult.Failure
        assertEquals(CloudPlaybackSourceFailure.AuthRequired, mismatch.failure)
        assertEquals(1, standardCalls)
        assertEquals(1, liteCalls)
    }

    @Test
    fun liteRepositoryUsesLiteLogicalSourceAndGeneric503StaysProviderFailure() = runBlocking {
        var dispatched: AuthenticatedRequest? = null
        val context = context(
            KugouSessionNamespace.LITE,
            executor = AuthenticatedRequestExecutor { request ->
                dispatched = request
                AuthenticatedResponse(503, "synthetic provider failure")
            },
        )
        val result = KugouCloudPlaybackSourceRepository(
            expectedNamespace = KugouSessionNamespace.LITE,
            requestFactory = ::liteCloudPlaybackRequest,
            isCurrent = { true },
        ).resolve(context, source(KugouSessionNamespace.LITE)) as CloudPlaybackSourceResult.Failure

        assertEquals(KugouBackend.LITE, requireNotNull(dispatched).backend)
        assertEquals("cloud-source-resolve", dispatched!!.purpose.value)
        assertEquals(CloudPlaybackSourceFailure.ProviderFailure(503), result.failure)
    }

    @Test
    fun productionServiceContextRouterFailsClosedAcrossNamespaceEvenForSameUid() {
        val standard = context(KugouSessionNamespace.STANDARD)
        val lite = context(KugouSessionNamespace.LITE)
        val standardSource = source(KugouSessionNamespace.STANDARD)
        val liteSource = source(KugouSessionNamespace.LITE)

        assertSame(standard, playbackServiceCloudContext(standardSource, standard, lite))
        assertSame(lite, playbackServiceCloudContext(liteSource, standard, lite))
        assertNull(playbackServiceCloudContext(liteSource, standard, standard))

        val contradictoryLite = lite.copy(
            sessionGeneration = SessionGeneration(1, KugouSessionNamespace.STANDARD),
        )
        assertNull(playbackServiceCloudContext(liteSource, standard, contradictoryLite))
    }

    @Test
    fun liteLateResultCannotFallBackToStandardAuthorityAfterLiteDisappears() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var standard: AuthenticatedRequestContext? = context(KugouSessionNamespace.STANDARD)
        var lite: AuthenticatedRequestContext? = context(KugouSessionNamespace.LITE)
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        val owner = CloudPlaybackSourceStateMachine(
            scope = scope,
            repository = CloudPlaybackSourceRepository { _, _ ->
                CompletableDeferred<CloudPlaybackSourceResult>().also(calls::add)
                    .let { withContext(NonCancellable) { it.await() } }
            },
            contextProvider = { standard },
            sourceContextProvider = { source ->
                playbackServiceCloudContext(source, standard, lite)
            },
        )
        val entry = entry(KugouSessionNamespace.LITE)

        try {
            owner.reconcile(listOf(entry), entry.occurrenceId)
            assertEquals(1, calls.size)

            lite = null
            owner.onAuthChanged()
            assertTrue(owner.stateFor(entry.occurrenceId) is CloudPlaybackSourceState.Failed)
            assertEquals(1, calls.size)

            calls.single().complete(
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stale-lite", null)),
            )
            yield()
            val state = owner.stateFor(entry.occurrenceId)
            assertTrue(state is CloudPlaybackSourceState.Failed)
            assertEquals(
                CloudPlaybackSourceFailure.AuthRequired,
                (state as CloudPlaybackSourceState.Failed).failure,
            )
        } finally {
            owner.release()
            scope.cancel()
        }
    }

    private fun source(namespace: KugouSessionNamespace): PlaybackSourceContext.PrivateMusicCloudResolution {
        val base = cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        return base.copy(membershipId = base.membershipId.copy(sessionNamespace = namespace))
    }

    private fun entry(namespace: KugouSessionNamespace): PlaybackQueueEntry =
        cloudTestEntry().copy(sourceContext = source(namespace))

    private fun context(
        namespace: KugouSessionNamespace,
        generation: Long = 1,
        executor: AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
            AuthenticatedResponse(200, """{"status":1,"data":{"url":"https://media.test/cloud"}}""")
        },
    ): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = account,
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = executor,
        sessionNamespace = namespace,
    )
}
