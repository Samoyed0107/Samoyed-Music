package com.wenking.samoyedmusic.data.remote.kugou.video

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.OkHttpKugouAuthTransport
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test

class StandardMvWireObservationTest {
    @Test fun countsOnlyActuallyEnqueuedTaggedBehaviors() = runBlocking {
        val observation = StandardMvWireObservation()
        var enqueueCount = 0
        val transport = OkHttpKugouAuthTransport(Call.Factory { request -> ImmediateCall(request) { enqueueCount++ } })
        kotlinx.coroutines.withContext(observation) {
            for (behavior in StandardMvBehavior.entries) {
                transport.execute(Request.Builder().url("https://example.invalid/").tag(StandardMvBehavior::class.java, behavior).build())
            }
            transport.execute(Request.Builder().url("https://example.invalid/").build())
        }
        assertEquals(3, enqueueCount)
        assertEquals(1, observation.count(StandardMvBehavior.PLAY))
        assertEquals(1, observation.count(StandardMvBehavior.DOWNLOAD))
    }

    @Test fun staleAdmissionDoesNotIncrementNetworkCount() = runBlocking {
        val generations = SessionGenerationAuthority()
        val coordinator = AuthenticatedDispatchCoordinator(Any(), generations)
        val admission = coordinator.binding(generations.current(), KugouBackend.STANDARD)
        generations.advance()
        var enqueueCount = 0
        val observation = StandardMvWireObservation()
        val transport = OkHttpKugouAuthTransport(Call.Factory { request -> ImmediateCall(request) { enqueueCount++ } })
        kotlinx.coroutines.withContext(observation) {
            transport.executeAuthenticated(Request.Builder().url("https://example.invalid/")
                .tag(StandardMvBehavior::class.java, StandardMvBehavior.PLAY).build(), admission)
        }
        assertEquals(0, enqueueCount)
        assertEquals(0, observation.count(StandardMvBehavior.PLAY))
    }

    private class ImmediateCall(private val wire: Request, private val started: () -> Unit) : Call {
        override fun request() = wire
        override fun execute(): Response = error("Only asynchronous transport is accepted")
        override fun enqueue(responseCallback: Callback) {
            started()
            responseCallback.onResponse(this, Response.Builder().request(wire).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("{}".toResponseBody()).build())
        }
        override fun cancel() = Unit
        override fun isExecuted() = false
        override fun isCanceled() = false
        override fun timeout() = Timeout.NONE
        override fun addEventListener(eventListener: EventListener) = Unit
        override fun <T : Any> tag(type: kotlin.reflect.KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: kotlin.reflect.KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun clone(): Call = ImmediateCall(wire, started)
    }
}
