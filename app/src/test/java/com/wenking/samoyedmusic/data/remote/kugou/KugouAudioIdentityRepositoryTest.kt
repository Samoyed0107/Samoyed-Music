package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class KugouAudioIdentityRepositoryTest {
    private val repository = KugouAudioIdentityRepository()
    private val lookup = KugouAudioIdentityLookup("111", null, null)

    @Test
    fun currentSessionHydratesExactlyOnceAndKeepsNamespacesIndependent() = runBlocking {
        var calls = 0
        val context = context { request ->
            calls++
            assertEquals("/kmr/v2/audio", request.endpoint)
            AuthenticatedResponse(200, BODY)
        }
        val result = repository.hydrate(lookup, context) { true } as KugouAuthenticatedTrackerDataResult.Success
        assertEquals(KugouAudioIdentity("222", "333", "444"), result.value)
        assertEquals(1, calls)
    }

    @Test
    fun staleBeforeDispatchAndInvalidLocatorNeverExecute() = runBlocking {
        val context = context { error("Stale/invalid metadata request must not dispatch") }
        assertEquals(KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            repository.hydrate(lookup, context) { false })
        assertEquals(KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse),
            repository.hydrate(lookup.copy(mixSongId = "0"), context) { true })
    }

    @Test
    fun sessionChangedDuringHttpCannotPublishMetadata() = runBlocking {
        var current = true
        val context = context { current = false; AuthenticatedResponse(200, BODY) }
        assertEquals(KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            repository.hydrate(lookup, context) { current })
    }

    @Test
    fun cancelledAttemptRejectsEvenNonCancellableTransportCompletion() = runBlocking {
        val response = CompletableDeferred<AuthenticatedResponse>()
        val started = CompletableDeferred<Unit>()
        var published = false
        val context = context { started.complete(Unit); withContext(NonCancellable) { response.await() } }
        val pending = launch {
            repository.hydrate(lookup, context) { true }
            published = true
        }
        started.await()
        pending.cancel()
        response.complete(AuthenticatedResponse(200, BODY))
        pending.join()
        assertFalse(published)
    }

    @Test
    fun provenTransportFailureSurvivesHydrationWithoutChangingAuthority() = runBlocking {
        val current = context { AuthenticatedResponse(599, "Network", transportFailure = AuthFailure.Network,
            automaticRecoveryAllowed = true) }
        val result = repository.hydrate(lookup, current) { it === current } as KugouAuthenticatedTrackerDataResult.Failure
        assertEquals(KugouAuthenticatedTrackerFailure.Transport, result.failure)
        assertTrue("concrete transport proof must survive identity resolution", result.automaticRecoveryAllowed)
    }

    private fun context(execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse) = AuthenticatedRequestContext(
        AccountIdentity(AccountProvider.KUGOU, "42"), SessionGeneration(1), AccountProvider.KUGOU,
        AuthenticatedDeviceContext("123", "uuid", "fixture-dfid", "android-test"), AuthenticatedRequestExecutor(execute),
    )

    companion object {
        private const val BODY = """{"status":1,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444}}]}"""
    }
}
