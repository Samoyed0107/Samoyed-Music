package com.wenking.samoyedmusic.core.lite

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okio.Buffer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Sanitized result only: no URL, descriptor, p, ciphertext, exception message or DFID. */
data class Lite529DispatchResult(
    val verdict: String,
    val httpStatus: Int?,
    val reason: String,
    internal val diagnostic: Lite529Admission.Diagnostic? = null,
) {
    /** Shared by the authorized harness; only fixed results and an optional enum are emitted. */
    internal fun sanitizedSummary(): String =
        "verdict=$verdict\nhttpStatus=$httpStatus\nreason=$reason\ndiagnostic=${diagnostic?.name ?: "NONE"}\n"
}

/** Explicit transport; ordinary production invokes it only after a visible consent action. */
class Lite529OneShotDispatch internal constructor(
    private val owner: Lite529RegistrationOwner,
    private val client: OkHttpClient,
) {
    constructor(owner: Lite529RegistrationOwner) : this(owner, boundedClient())

    init {
        require(!client.retryOnConnectionFailure && !client.followRedirects && !client.followSslRedirects)
    }

    fun execute(prepared: Lite529PreparedRequest): Lite529DispatchResult {
        owner.claimDispatch(prepared)
        var status: Int? = null
        return try {
            // Exactly one Call. No clone, enqueue, application retry or second request construction.
            client.newCall(prepared.toHttpRequest()).execute().use { response ->
                status = response.code
                if (response.code != 200) {
                    return@use sanitizedResult(owner.admitProviderResponse(prepared, response.code, byteArrayOf()), response.code)
                }
                val body = response.body ?: throw IOException("Missing body")
                if (body.contentLength() > RESPONSE_CAP) throw IOException("Response exceeds cap")
                val buffer = Buffer()
                val source = body.source()
                while (true) {
                    val read = source.read(buffer, minOf(8192L, RESPONSE_CAP + 1L - buffer.size))
                    if (read == -1L) break
                    if (buffer.size > RESPONSE_CAP) throw IOException("Response exceeds cap")
                }
                sanitizedResult(owner.admitProviderResponse(prepared, response.code, buffer.readByteArray()), response.code)
            }
        } catch (_: Exception) {
            owner.abandonInMemoryExchange()
            Lite529DispatchResult("AUDIO_INITIAL_REGISTRATION_UNKNOWN_OUTCOME",status,"TRANSPORT_OR_RUNTIME_UNCERTAINTY")
        }
    }

    private fun sanitizedResult(admission: Lite529Admission, status: Int): Lite529DispatchResult = when (admission) {
        is Lite529Admission.Accepted -> Lite529DispatchResult("AUDIO_INITIAL_REGISTRATION_PROVIDER_ACCEPTED",status,"PERSISTED")
        is Lite529Admission.Rejected -> Lite529DispatchResult("AUDIO_INITIAL_REGISTRATION_PROVIDER_REJECTED",status,admission.reason.name,admission.diagnostic)
    }

    companion object {
        const val RESPONSE_CAP = 65536L

        internal fun boundedClient(): OkHttpClient {
            val connects = AtomicInteger()
            val exchanges = AtomicInteger()
            return OkHttpClient.Builder()
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .proxy(Proxy.NO_PROXY)
                .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                .callTimeout(30, TimeUnit.SECONDS).connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.SECONDS)
                .eventListener(object : EventListener() {
                    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                        if (connects.incrementAndGet() != 1) throw IOException("Connection budget exhausted")
                    }
                })
                .addNetworkInterceptor { chain ->
                    if (exchanges.incrementAndGet() != 1) throw IOException("Exchange budget exhausted")
                    chain.proceed(chain.request())
                }.build()
        }
    }
}
