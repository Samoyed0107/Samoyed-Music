package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.auth.OkHttpKugouAuthTransport
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteAudioSourceExchangeResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.OkHttpLiteAudioSourceExchange
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import java.io.*
import java.net.*
import javax.net.ssl.SSLException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class RemoteTransportRecoveryProofTest {
    @Test fun onlyConcreteTransientCausesPermitAutomaticRecovery() {
        for (cause in listOf(SocketException("reset"), SocketTimeoutException("read"), UnknownHostException("dns"))) {
            assertTrue(cause.isTransientRemoteTransportFailure())
        }
        for (cause in listOf(IOException("opaque"), EOFException(), ProtocolException(),
            InterruptedIOException(), SSLException("certificate"), IOException(SSLException("tls")))) {
            assertFalse("cause=${cause.javaClass.simpleName}", cause.isTransientRemoteTransportFailure())
        }
        assertFalse(InterruptedIOException("timeout").isTransientRemoteTransportFailure())
        assertFalse(InterruptedIOException("timeout").isTransientRemoteTransportFailure(100L, 99L))
        assertTrue(InterruptedIOException("timeout").isTransientRemoteTransportFailure(100L, 100L))
        assertFalse(InterruptedIOException("interrupted").isTransientRemoteTransportFailure(100L, 100L))
        assertFalse(SSLException("tls").apply { initCause(SocketException("reset")) }.isTransientRemoteTransportFailure())
    }

    @Test fun actualTransportResultsPreserveProofWithoutReclassifyingOpaqueErrors() = runBlocking {
        val request = Request.Builder().url("https://media.test/source").build()
        for ((cause, allowed) in listOf(SocketException("reset") to true, SocketTimeoutException("read") to true,
            SSLException("certificate") to false, IOException("opaque") to false)) {
            val client = OkHttpClient.Builder().retryOnConnectionFailure(false).addInterceptor { throw cause }.build()
            try {
                val standard = KugouHttpClient(client).execute(request) as RemoteDataResult.Failure
                val authenticated = OkHttpKugouAuthTransport(client).execute(request) as AuthGatewayResult.Failure
                val lite = OkHttpLiteAudioSourceExchange(client).execute(request) as LiteAudioSourceExchangeResult.Transport
                assertEquals("Standard ${cause.javaClass.simpleName}", allowed, standard.automaticRecoveryAllowed)
                assertEquals("Authenticated ${cause.javaClass.simpleName}", allowed, authenticated.automaticRecoveryAllowed)
                assertEquals("Lite ${cause.javaClass.simpleName}", allowed, lite.automaticRecoveryAllowed)
            } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
        }
    }
    @Test fun actualOkHttpCallDeadlineCarriesARecoverableTimeoutProof() = runBlocking {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = kotlin.concurrent.thread(isDaemon = true, name = "resolver-deadline-http") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                kotlin.concurrent.thread(isDaemon = true) {
                    socket.use {
                        runCatching { Thread.sleep(1_000) } // readTimeout is 2s; callTimeout alone must win.
                    }
                }
            }
        }
        val errors = java.util.concurrent.CopyOnWriteArrayList<IOException>()
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false)
            .callTimeout(250, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .eventListener(object : okhttp3.EventListener() {
                override fun callFailed(call: okhttp3.Call, ioe: IOException) { errors += ioe }
            }).build()
        try {
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/slow").build()
            val standard = KugouHttpClient(client).execute(request) as RemoteDataResult.Failure
            val authenticated = OkHttpKugouAuthTransport(client).execute(request) as AuthGatewayResult.Failure
            val lite = OkHttpLiteAudioSourceExchange(client).execute(request) as LiteAudioSourceExchangeResult.Transport
            println("CALL_TIMEOUT_PROOF " + errors.map { e -> generateSequence<Throwable>(e) { it.cause }.map { it.javaClass.simpleName + ":" + it.message }.toList() })
            assertEquals(3, errors.size)
            assertTrue(errors.all { it is InterruptedIOException && it.message == "timeout" })
            assertEquals(listOf(true, true, true), listOf(standard.automaticRecoveryAllowed,
                authenticated.automaticRecoveryAllowed, lite.automaticRecoveryAllowed))
        } finally {
            server.close(); worker.join(1_000)
            client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll()
        }
    }

}
