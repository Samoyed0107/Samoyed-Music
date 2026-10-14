package com.wenking.samoyedmusic.feature.video

import androidx.media3.common.C
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient

/**
 * Debug/test-only bounded transport meter shared by the durable androidTest harness and JVM
 * loopback tests. This source set is excluded from release APKs.
 */
internal class BoundedVideoTransportMeter(
    private val requestCap: Int = DEFAULT_REQUEST_CAP,
    private val byteCap: Long = DEFAULT_BYTE_CAP,
    private val acceptedHosts: Set<String> = DEFAULT_ACCEPTED_HOSTS,
) : LiteVideoTransportObserver {
    private val networkRequests = AtomicLong(0)
    private val openCount = AtomicLong(0)
    private val readBytes = AtomicLong(0)
    private val rangeCount = AtomicLong(0)
    private val nonzeroRangeCount = AtomicLong(0)
    private val redirects = AtomicLong(0)
    private val credentialRejections = AtomicLong(0)
    private val statusCodes = mutableListOf<Int>()
    private val hostNames = linkedSetOf<String>()
    private val hostCategories = linkedSetOf<String>()
    private val snapshot = AtomicReference<BoundedVideoTransportSnapshot?>(null)
    private val emitted = AtomicBoolean(false)
    private val lock = Any()

    override fun onOpen(position: Long, length: Long) {
        requireActive()
        openCount.incrementAndGet()
        if (position != 0L || length != C.LENGTH_UNSET.toLong()) {
            rangeCount.incrementAndGet()
        }
        if (position > 0L) {
            nonzeroRangeCount.incrementAndGet()
        }
    }

    override fun onRejectedRequestHeaders() {
        requireActive()
        credentialRejections.incrementAndGet()
    }

    override fun onResponse(responseCode: Int, position: Long) {
        requireActive()
        synchronized(lock) {
            statusCodes += responseCode
        }
        if (responseCode in 300..399) {
            redirects.incrementAndGet()
        }
    }

    override fun limitReadLength(requested: Int): Int {
        requireActive()
        val remaining = byteCap - readBytes.get()
        if (remaining <= 0L) {
            throw LiteVideoTransportException(
                invariant = "BOUNDED_MEDIA_BYTE_CAP_EXCEEDED",
            )
        }
        return minOf(requested.toLong(), remaining).toInt()
    }

    override fun onBytesRead(count: Int) {
        requireActive()
        val total = readBytes.addAndGet(count.toLong())
        if (total > byteCap) {
            throw AssertionError("Bounded media byte cap accounting exceeded hard limit.")
        }
    }

    fun createFactory(
        loopbackProxyPort: Int? = null,
        forceNonzeroPosition: Long? = null,
    ): LiteZeroRedirectHttpDataSourceFactory {
        require(forceNonzeroPosition == null || forceNonzeroPosition > 0L)
        val builder = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .addInterceptor { chain ->
                requireActive()
                val request = chain.request()
                val count = networkRequests.incrementAndGet()
                if (count > requestCap) {
                    throw LiteVideoTransportException(
                        invariant = "BOUNDED_MEDIA_REQUEST_CAP_EXCEEDED",
                    )
                }
                val host = request.url.host
                if (host !in acceptedHosts) {
                    throw LiteVideoTransportException(
                        invariant = "BOUNDED_MEDIA_HOST_REJECTED",
                    )
                }
                val sensitivePresent = SENSITIVE_HEADERS.any { request.header(it) != null }
                if (sensitivePresent) {
                    credentialRejections.incrementAndGet()
                    throw LiteVideoTransportException(
                        invariant = "BOUNDED_MEDIA_CREDENTIAL_HEADER_REJECTED",
                    )
                }
                synchronized(lock) {
                    hostNames += host
                    hostCategories += if (host in DEFAULT_ACCEPTED_HOSTS) {
                        "CANONICAL_LITE_VIDEO_HOST"
                    } else {
                        "EXPLICIT_TEST_AUTHORITY"
                    }
                }
                chain.proceed(request)
            }
        if (loopbackProxyPort != null) {
            require(loopbackProxyPort in 1..65535)
            builder.proxy(
                Proxy(
                    Proxy.Type.HTTP,
                    InetSocketAddress("127.0.0.1", loopbackProxyPort),
                ),
            )
        }
        return LiteZeroRedirectHttpDataSourceFactory(
            client = builder.build(),
            observer = this,
            dataSpecTransform = if (forceNonzeroPosition == null) {
                { it }
            } else {
                { dataSpec -> dataSpec.subrange(forceNonzeroPosition) }
            },
        )
    }

    fun finish(
        terminalInvariant: String,
        terminalFailureClassification: String = terminalInvariant,
    ): BoundedVideoTransportSnapshot {
        require(terminalInvariant.isNotBlank())
        require(terminalFailureClassification.isNotBlank())
        snapshot.get()?.let { return it }
        val created = synchronized(lock) {
            BoundedVideoTransportSnapshot(
                cdnNetworkRequests = networkRequests.get(),
                dataSourceOpenCount = openCount.get(),
                appReadBytes = readBytes.get(),
                statusCodes = statusCodes.toList(),
                rangeRequests = rangeCount.get(),
                nonzeroRangeRequests = nonzeroRangeCount.get(),
                redirectCount = redirects.get(),
                acceptedHostNames = hostNames.toList(),
                acceptedHostCategories = hostCategories.toList(),
                credentialHeaderRejectionCount = credentialRejections.get(),
                terminalInvariant = terminalInvariant,
                terminalFailureClassification = terminalFailureClassification,
            )
        }
        snapshot.compareAndSet(null, created)
        return requireNotNull(snapshot.get())
    }

    fun emitFinalSnapshotExactlyOnce(
        terminalInvariant: String,
        terminalFailureClassification: String = terminalInvariant,
        emit: (BoundedVideoTransportSnapshot) -> Unit,
    ): BoundedVideoTransportSnapshot {
        val final = finish(terminalInvariant, terminalFailureClassification)
        if (emitted.compareAndSet(false, true)) {
            emit(final)
        }
        return final
    }

    private fun requireActive() {
        if (snapshot.get() != null) {
            throw IOException("Bounded transport meter is already finalized.")
        }
    }

    companion object {
        const val DEFAULT_REQUEST_CAP: Int = 4
        const val DEFAULT_BYTE_CAP: Long = 8L * 1024L * 1024L
        val DEFAULT_ACCEPTED_HOSTS: Set<String> = setOf(
            "fsmvandroid.kugou.com",
            "fsmvandroid.tx.kugou.com",
            "fsmvpc.kugou.com",
            "fsmvpc.tx.kugou.com",
        )
        private val SENSITIVE_HEADERS = setOf(
            "Authorization",
            "Cookie",
            "Proxy-Authorization",
        )
    }
}

internal data class BoundedVideoTransportSnapshot(
    val cdnNetworkRequests: Long,
    val dataSourceOpenCount: Long,
    val appReadBytes: Long,
    val statusCodes: List<Int>,
    val rangeRequests: Long,
    val nonzeroRangeRequests: Long,
    val redirectCount: Long,
    val acceptedHostNames: List<String>,
    val acceptedHostCategories: List<String>,
    val credentialHeaderRejectionCount: Long,
    val terminalInvariant: String,
    val terminalFailureClassification: String,
)
